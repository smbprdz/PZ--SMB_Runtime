package com.simbaproduz.smbruntime;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Module targets another startup agent defined before the Runtime registered.
 *
 * <p>A performance agent may load some game classes in its own premain (an
 * agent that adds nested classes to a game class loads the outer class to
 * define them). Such a class never passes the Runtime's definition hook, so
 * before core 0.7.9 its owners were refused as
 * {@code rejected_target_already_loaded}. Now, when the JVM can retransform
 * it, the owners stay prepared and, right after activation and still before
 * the game's main class runs, the class is retransformed once: the JVM hands
 * this transformer the bytes it was defined with, the dispatcher picks the
 * candidate by exact equality and returns the output of the owners that take
 * it. The JVM only accepts new method bodies on a defined class: an output
 * that changes anything else is refused before the JVM sees it, and a
 * refusal of the JVM itself is handled the same way; either way every
 * active owner of the class is disabled as
 * {@code rejected_target_already_loaded}, with the reason.</p>
 *
 * <p>The transformer stays registered for those classes only, so a later
 * retransformation by another agent gets the same output again.</p>
 *
 * <p>The server the game starts for its Host button runs the Runtime from the
 * bootstrap agent, which cannot retransform. When the client hands that
 * server the instrumentation bridge as well ({@value #LATE_PROPERTY}={@value
 * #LATE_BRIDGE}), the owners of a class loaded before the Runtime wait for
 * it: the bridge's premain runs right after the bootstrap's, still before
 * the game, and its instrumentation retransforms them. Without the bridge,
 * the owners are refused as before when the server's main class loads.</p>
 */
final class SMBRuntimeLateTargets implements ClassFileTransformer {
    static final String LATE_PROPERTY = "smb.runtime.lateTargets";
    static final String LATE_BRIDGE = "bridge";
    private static final String SERVER_MAIN_INTERNAL = "zombie/network/GameServer";
    private static final AtomicReference<Set<String>> PENDING =
            new AtomicReference<>(Set.of());
    private final SMBRuntimeV2Dispatcher dispatcher;
    private final Set<String> targets;

    private SMBRuntimeLateTargets(SMBRuntimeV2Dispatcher dispatcher,
            Set<String> targets) {
        this.dispatcher = dispatcher;
        this.targets = Set.copyOf(targets);
    }

    /**
     * Loaded classes the Runtime may retransform: exactly one class of that
     * name, defined by the system class loader and modifiable. Empty when
     * the JVM cannot retransform.
     */
    static Set<String> retransformable(Instrumentation instrumentation,
            Set<String> loadedInternalNames) {
        if (instrumentation == null || loadedInternalNames.isEmpty()
                || !instrumentation.isRetransformClassesSupported()) {
            return Set.of();
        }
        Map<String, List<Class<?>>> byName = loadedByName(instrumentation,
                loadedInternalNames);
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Map.Entry<String, List<Class<?>>> entry : byName.entrySet()) {
            List<Class<?>> types = entry.getValue();
            if (types.size() == 1
                    && types.getFirst().getClassLoader()
                            == ClassLoader.getSystemClassLoader()
                    && instrumentation.isModifiableClass(types.getFirst())) {
                result.add(entry.getKey());
            }
        }
        return Set.copyOf(result);
    }

    /**
     * Loaded targets that may wait for the instrumentation bridge: only when
     * this JVM cannot retransform and the launch says the bridge follows.
     */
    static Set<String> awaitingBridge(Instrumentation instrumentation,
            Set<String> loadedInternalNames) {
        if (instrumentation == null || loadedInternalNames.isEmpty()
                || instrumentation.isRetransformClassesSupported()
                || !LATE_BRIDGE.equals(System.getProperty(LATE_PROPERTY, ""))) {
            return Set.of();
        }
        Map<String, List<Class<?>>> byName = loadedByName(instrumentation,
                loadedInternalNames);
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Map.Entry<String, List<Class<?>>> entry : byName.entrySet()) {
            List<Class<?>> types = entry.getValue();
            if (types.size() == 1
                    && types.getFirst().getClassLoader()
                            == ClassLoader.getSystemClassLoader()
                    && instrumentation.isModifiableClass(types.getFirst())) {
                result.add(entry.getKey());
            }
        }
        return Set.copyOf(result);
    }

    /**
     * Called by the bridge handoff: retransforms the targets waiting for it
     * with the bridge's instrumentation. Nothing happens when none wait.
     */
    static void resolvePending(Instrumentation instrumentation) {
        Set<String> waiting = PENDING.getAndSet(Set.of());
        if (waiting.isEmpty()) {
            return;
        }
        SMBRuntimeReport.event("module_v2_late_targets_bridge",
                "targets", String.join(",", waiting));
        retransform(instrumentation, waiting);
    }

    /** Refuses the owners of every target still waiting for the bridge. */
    static void rejectPending(String reason) {
        Set<String> waiting = PENDING.getAndSet(Set.of());
        for (String target : waiting) {
            SMBRuntimeModulesV2.rejectLoadedTarget(target, reason);
        }
    }

    static Set<String> pending() {
        return PENDING.get();
    }

    /**
     * Retransforms each deferred target that has an output published after
     * activation. A refusal disables that target's active owners; other
     * targets and modules continue. In a JVM that cannot retransform, the
     * targets wait for the bridge (see {@link #awaitingBridge}).
     */
    static void retransform(Instrumentation instrumentation, Set<String> deferred) {
        if (instrumentation == null || deferred == null || deferred.isEmpty()) {
            return;
        }
        if (!instrumentation.isRetransformClassesSupported()) {
            PENDING.set(Set.copyOf(deferred));
            try {
                instrumentation.addTransformer(new BridgeDeadline(), false);
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                rejectPending("deadline_" + throwable.getClass().getSimpleName());
            }
            return;
        }
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.currentDispatcher();
        if (dispatcher == null) {
            return;
        }
        try {
            instrumentation.addTransformer(
                    new SMBRuntimeLateTargets(dispatcher, deferred), true);
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            for (String target : deferred) {
                SMBRuntimeModulesV2.rejectLoadedTarget(target,
                        "transformer_" + throwable.getClass().getSimpleName());
            }
            return;
        }
        Map<String, List<Class<?>>> byName = loadedByName(instrumentation, deferred);
        for (String target : deferred) {
            if (!dispatcher.hasPublishedOutput(target)) {
                continue;
            }
            List<Class<?>> types = byName.getOrDefault(target, List.of());
            if (types.size() != 1) {
                SMBRuntimeModulesV2.rejectLoadedTarget(target,
                        "loaded_" + types.size());
                continue;
            }
            try {
                instrumentation.retransformClasses(types.getFirst());
                SMBRuntimeReport.event("module_v2_target_retransformed",
                        "target", target);
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                String message = throwable.getMessage();
                SMBRuntimeModulesV2.rejectLoadedTarget(target,
                        throwable.getClass().getSimpleName()
                                + (message == null ? "" : ": " + (message.length() > 120
                                        ? message.substring(0, 120) : message)));
            }
        }
    }

    @Override
    public byte[] transform(Module module, ClassLoader loader, String className,
            Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
            byte[] classfileBuffer) {
        if (classBeingRedefined == null || className == null
                || !targets.contains(className)
                || loader != ClassLoader.getSystemClassLoader()) {
            return null;
        }
        return dispatcher.transformLoaded(className, classfileBuffer);
    }

    /**
     * The server's main class is the last moment for the bridge: owners
     * still waiting then are refused before any game code runs.
     */
    private static final class BridgeDeadline implements ClassFileTransformer {
        private final AtomicBoolean passed = new AtomicBoolean();

        @Override
        public byte[] transform(Module module, ClassLoader loader,
                String className, Class<?> classBeingRedefined,
                ProtectionDomain protectionDomain, byte[] classfileBuffer) {
            if (classBeingRedefined == null
                    && SERVER_MAIN_INTERNAL.equals(className)
                    && passed.compareAndSet(false, true)
                    && !PENDING.get().isEmpty()) {
                rejectPending("bridge_absent");
            }
            return null;
        }
    }

    private static Map<String, List<Class<?>>> loadedByName(
            Instrumentation instrumentation, Set<String> internalNames) {
        HashMap<String, List<Class<?>>> result = new HashMap<>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            String name = type.getName().replace('.', '/');
            if (internalNames.contains(name)) {
                result.computeIfAbsent(name, ignored -> new ArrayList<>()).add(type);
            }
        }
        return result;
    }

    private static void rethrowFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
        if (throwable instanceof Error error
                && "java.lang.ThreadDeath".equals(error.getClass().getName())) {
            throw error;
        }
    }
}
