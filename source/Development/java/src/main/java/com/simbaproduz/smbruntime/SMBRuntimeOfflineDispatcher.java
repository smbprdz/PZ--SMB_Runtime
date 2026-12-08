package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Generic offline transformation pipeline for the official application loader.
 *
 * <p>Core targets remain fixed platform capabilities. Optional target
 * ownership comes exclusively from signed descriptors accepted before any
 * leaf module is installed.</p>
 */
final class SMBRuntimeOfflineDispatcher {
    private static final int CONTRACT_VERSION = 2;
    private static final String CORE = "com.simbaproduz.smb-runtime";
    private static final String[] CORE_TARGETS = {
        SMBRuntimeConstants.EXPOSER_CLASS
    };

    private final SMBRuntimeTransformer coreTransformer =
            new SMBRuntimeTransformer();
    private final Map<String, String> targetOwners;
    private final String[] targetClasses;
    private final AtomicBoolean activationAttempted = new AtomicBoolean();
    private final AtomicBoolean activationComplete = new AtomicBoolean();
    private volatile boolean activationInProgress;
    private volatile SMBRuntimeV2Dispatcher protocol2Dispatcher;

    SMBRuntimeOfflineDispatcher() {
        LinkedHashMap<String, String> owners = new LinkedHashMap<>();
        for (String target : CORE_TARGETS) {
            requireTargetName(target);
            owners.put(target, CORE);
        }
        LinkedHashSet<String> reserved = new LinkedHashSet<>(
                SMBRuntimeTransformer.targetClasses(false));
        for (String target : SMBRuntimeModulesV2.targetsForMode(
                SMBRuntimeMode.CLIENT, reserved)) {
            requireTargetName(target);
            String previous = owners.putIfAbsent(target, "module-v2");
            if (previous != null) {
                throw new IllegalStateException(
                        "offline target has multiple owners: " + target);
            }
        }
        targetOwners = Map.copyOf(owners);
        targetClasses = owners.keySet().toArray(String[]::new);
    }

    int contractVersion() {
        return CONTRACT_VERSION;
    }

    String[] targetClasses() {
        return targetClasses.clone();
    }

    boolean activateModules(Path gameJar) {
        if (activationComplete.get()) {
            return true;
        }
        if (!activationAttempted.compareAndSet(false, true)) {
            return activationComplete.get();
        }
        activationInProgress = true;
        try {
            LinkedHashSet<String> reserved = new LinkedHashSet<>(
                    SMBRuntimeTransformer.targetClasses(false));
            protocol2Dispatcher = SMBRuntimeModulesV2.prepare(
                    gameJar, SMBRuntimeMode.CLIENT,
                    SMBRuntimeExecutionRoute.OFFLINE, reserved);
            SMBRuntimeModulesV2.activate();
            SMBRuntimeReport.event("offline_dispatcher_modules_ready",
                    "modules", SMBRuntimeModulesV2.statusSummary(),
                    "targets", Integer.toString(targetClasses.length));
            SMBRuntimeAgent.reportNativeBridgeStatus();
            activationComplete.set(true);
            return true;
        } finally {
            activationInProgress = false;
            if (!activationComplete.get()) {
                activationAttempted.set(false);
            }
        }
    }

    boolean noteReentrantTargetLoad(String className) {
        if (!activationInProgress || className == null) {
            return false;
        }
        String owner = targetOwners.get(className);
        if (owner == null || CORE.equals(owner)) {
            return false;
        }
        SMBRuntimeModulesV2.noteTargetLoadDuringInitialization(className);
        // Any optional target requested while Runtime is INITIALIZING must stay
        // undefined.  The owning lifecycle records the offending leaf so that
        // healthy siblings can continue.
        return true;
    }

    byte[] transformOffline(String className, byte[] classfileBuffer) {
        if (className == null || classfileBuffer == null) {
            return null;
        }
        String owner = targetOwners.get(className);
        if (CORE.equals(owner)) {
            return coreTransformer.transformOffline(className, classfileBuffer);
        }
        if (owner == null) {
            return null;
        }
        SMBRuntimeV2Dispatcher candidate = protocol2Dispatcher;
        return candidate == null
                ? null : candidate.transformClass(className, classfileBuffer);
    }

    /**
     * Package-private contract probe for duplicate-owner rejection between
     * loader groups (core targets and the protocol 2 host). Leaves that share
     * a target through a chain are one group here: the protocol 2 host owns
     * the target and composes the chain itself.
     */
    static void requireUniqueTargets(String[]... groups) {
        LinkedHashMap<String, String> declarations = new LinkedHashMap<>();
        for (int index = 0; index < groups.length; index++) {
            String[] targets = groups[index];
            if (targets == null) {
                throw new IllegalStateException("null target group " + index);
            }
            for (String target : targets) {
                requireTargetName(target);
                String previous = declarations.putIfAbsent(
                        target, "group-" + index);
                if (previous != null) {
                    throw new IllegalStateException(
                            "offline target has multiple owners: " + target);
                }
            }
        }
    }

    /**
     * Contract probe used by automated fixture modules. Legacy declarations
     * stay exclusive per target; modules named in {@code chainModules} may
     * share a target after at most one legacy owner, which always comes
     * first in the returned owner list.
     */
    static Map<String, List<String>> buildTargetOwners(
            Map<String, List<String>> declarations, Set<String> chainModules) {
        Set<String> chain = chainModules == null ? Set.of() : chainModules;
        LinkedHashMap<String, List<String>> owners = new LinkedHashMap<>();
        LinkedHashMap<String, String> legacy = new LinkedHashMap<>();
        List<String> moduleNames = new ArrayList<>(declarations.keySet());
        moduleNames.sort((left, right) -> {
            boolean leftChain = chain.contains(left);
            boolean rightChain = chain.contains(right);
            if (leftChain != rightChain) {
                return leftChain ? 1 : -1;
            }
            return left.compareTo(right);
        });
        for (String module : moduleNames) {
            List<String> targets = declarations.get(module);
            if (module == null || module.isBlank() || targets == null) {
                throw new IllegalStateException(
                        "invalid offline module declaration");
            }
            for (String target : targets) {
                requireTargetName(target);
                if (!chain.contains(module)) {
                    String previous = legacy.putIfAbsent(target, module);
                    if (previous != null) {
                        throw new IllegalStateException(
                                "offline target " + target + " owned by "
                                        + previous + " and " + module);
                    }
                }
                owners.computeIfAbsent(target, ignored -> new ArrayList<>())
                        .add(module);
            }
        }
        LinkedHashMap<String, List<String>> frozen = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : owners.entrySet()) {
            frozen.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(frozen);
    }

    static String[] orderedTargets(String[] core, Set<String> modules) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        result.addAll(List.of(core));
        result.addAll(modules);
        return result.toArray(String[]::new);
    }

    private static void requireTargetName(String target) {
        if (target == null || target.isBlank() || !target.startsWith("zombie/")
                || target.endsWith("/") || target.indexOf('.') >= 0) {
            throw new IllegalStateException("invalid offline target: " + target);
        }
    }
}
