package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Mode-aware protocol 2 module loader owned by the generic Runtime host. */
final class SMBRuntimeModulesV2 {
    private static final int MAX_MODULES = 64;
    private static final int MAX_TOTAL_TARGETS = 256;
    private static final int MAX_CLASS_BYTES = 16 * 1024 * 1024;
    private static final int MAX_EXPOSERS = 16;
    private static final LinkedHashMap<String, SMBRuntimeModuleDescriptorV2>
            DESCRIPTORS = new LinkedHashMap<>();
    private static final LinkedHashMap<String, String> STATES =
            new LinkedHashMap<>();
    private static final IdentityHashMap<Object, Boolean> SEEN_EXPOSERS =
            new IdentityHashMap<>();
    private static final Set<String> PREMATURE_ENTRYPOINT_LOADS =
            ConcurrentHashMap.newKeySet();
    private static List<String> configuredEncoding = List.of();
    private static boolean configured;
    private static SMBRuntimeMode installedMode;
    private static SMBRuntimeExecutionRoute installedRoute;
    private static volatile SMBRuntimeV2Dispatcher dispatcher;
    private static volatile String currentLifecycleModuleId;
    private static volatile boolean activated;
    private static boolean instrumentationGranted;
    private static boolean undeliveredChecked;
    private static List<String> undeliveredModules = List.of();

    private SMBRuntimeModulesV2() {
    }

    static synchronized void configure(String[] encodedDescriptors) {
        String[] safe = encodedDescriptors == null
                ? new String[0] : encodedDescriptors.clone();
        List<String> requested = List.copyOf(Arrays.asList(safe));
        if (configured) {
            if (!configuredEncoding.equals(requested)) {
                throw new IllegalStateException(
                        "protocol 2 descriptors changed in-process");
            }
            return;
        }
        if (safe.length > MAX_MODULES) {
            throw new IllegalStateException("too many protocol 2 modules");
        }
        for (String encoded : safe) {
            SMBRuntimeModuleDescriptorV2 descriptor =
                    SMBRuntimeModuleDescriptorV2.decode(encoded);
            SMBRuntimeModuleDescriptorV2 previous = DESCRIPTORS.putIfAbsent(
                    descriptor.moduleId(), descriptor);
            if (previous != null) {
                throw new IllegalStateException(
                        "duplicate protocol 2 module: "
                                + descriptor.moduleId());
            }
            STATES.put(descriptor.moduleId(), "verified_not_selected");
        }
        configuredEncoding = requested;
        configured = true;
    }

    /**
     * Modules the bootstrap verified but could not list (see
     * {@link SMBRuntimeModuleDiscovery}). They join before the modules are
     * prepared; a module ID already configured keeps the bootstrap's choice.
     *
     * @return the module IDs that joined
     */
    static synchronized List<String> addRecovered(List<String> encodedDescriptors) {
        ensureConfigured();
        if (dispatcher != null) {
            throw new IllegalStateException("protocol 2 modules already prepared");
        }
        List<String> added = new ArrayList<>();
        for (String encoded : encodedDescriptors) {
            if (DESCRIPTORS.size() >= MAX_MODULES) {
                break;
            }
            SMBRuntimeModuleDescriptorV2 descriptor =
                    SMBRuntimeModuleDescriptorV2.decode(encoded);
            if (DESCRIPTORS.putIfAbsent(descriptor.moduleId(), descriptor) != null) {
                continue;
            }
            STATES.put(descriptor.moduleId(), "verified_not_selected");
            added.add(descriptor.moduleId());
        }
        return List.copyOf(added);
    }

    static synchronized Set<String> configuredModuleIds() {
        ensureConfigured();
        return Set.copyOf(DESCRIPTORS.keySet());
    }

    static synchronized List<String> configuredEntrypoints() {
        ensureConfigured();
        List<String> result = new ArrayList<>();
        for (SMBRuntimeModuleDescriptorV2 descriptor : DESCRIPTORS.values()) {
            result.add(descriptor.entrypoint());
        }
        return result;
    }

    static synchronized Set<String> targetsForMode(SMBRuntimeMode mode,
            Set<String> reservedTargets) {
        ensureConfigured();
        Set<String> reserved = reservedTargets == null
                ? Set.of() : Set.copyOf(reservedTargets);
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (SMBRuntimeModuleDescriptorV2 descriptor
                : selectEligible(mode, reserved, false)) {
            result.addAll(descriptor.targets());
        }
        return Collections.unmodifiableSet(result);
    }

    static synchronized SMBRuntimeV2Dispatcher prepare(
            Path gameJar, SMBRuntimeMode mode,
            SMBRuntimeExecutionRoute route, Set<String> reservedTargets) {
        ensureConfigured();
        if (dispatcher != null) {
            if (installedMode != mode || installedRoute != route) {
                throw new IllegalStateException(
                        "protocol 2 execution changed in-process");
            }
            return dispatcher;
        }
        Set<String> reserved = reservedTargets == null
                ? Set.of() : Set.copyOf(reservedTargets);
        List<SMBRuntimeModuleDescriptorV2> eligible =
                selectEligible(mode, reserved, true);

        List<SMBRuntimeV2Dispatcher.Registration> registrations =
                new ArrayList<>();
        for (SMBRuntimeModuleDescriptorV2 descriptor : eligible) {
            currentLifecycleModuleId = descriptor.moduleId();
            try {
                Class<?> raw = Class.forName(descriptor.entrypoint(), true,
                        ClassLoader.getSystemClassLoader());
                Object instance = raw.getDeclaredConstructor().newInstance();
                if (!(instance instanceof SMBRuntimeModule module)) {
                    throw new IllegalStateException(
                            "entrypoint does not implement protocol 2");
                }
                String implementationId = module.moduleId();
                Set<String> rawTargets = module.targetClasses();
                Set<String> implementationTargets = rawTargets == null
                        ? null : Collections.unmodifiableSet(
                                new LinkedHashSet<>(rawTargets));
                if (!descriptor.moduleId().equals(implementationId)
                        || implementationTargets == null
                        || !descriptor.targets().equals(
                                implementationTargets)) {
                    throw new IllegalStateException(
                            "entrypoint differs from signed descriptor");
                }
                if (consumePrematureEntrypointLoad(descriptor.moduleId())) {
                    rejectTargetLoadedDuringActivation(
                            descriptor.moduleId(), "entrypoint");
                    continue;
                }
                registrations.add(new SMBRuntimeV2Dispatcher.Registration(
                        descriptor, module, implementationId,
                        implementationTargets));
                STATES.put(descriptor.moduleId(), "loaded");
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                if (consumePrematureEntrypointLoad(descriptor.moduleId())) {
                    rejectTargetLoadedDuringActivation(
                            descriptor.moduleId(), "entrypoint");
                } else {
                    STATES.put(descriptor.moduleId(), "failed_load");
                    SMBRuntimeReport.event("module_v2_load_failed",
                            "module", descriptor.moduleId(),
                            "detail", throwable.getClass().getName(),
                            "runtimeContinues", "true");
                }
            } finally {
                currentLifecycleModuleId = null;
            }
        }

        SMBRuntimeV2Dispatcher candidate = new SMBRuntimeV2Dispatcher(
                gameJar, mode, route, registrations,
                SMBRuntimeReport.protocol2DiagnosticSink());
        // Publish the staged dispatcher before reading or preflighting targets
        // so the offline classloader can attribute and reject a premature load.
        dispatcher = candidate;
        installedMode = mode;
        installedRoute = route;
        Map<String, List<byte[]>> inputs;
        Map<String, Map<String, List<SMBRuntimeV2Dispatcher.Admission>>>
                admissions = new LinkedHashMap<>();
        try {
            inputs = readCandidateTargets(gameJar, registrations, admissions);
        } catch (IOException exception) {
            SMBRuntimeReport.event("module_v2_preflight_input_failed",
                    "detail", exception.getClass().getName(),
                    "runtimeContinues", "true");
            inputs = Map.of();
            admissions = Map.of();
        }
        SMBRuntimeV2Dispatcher.InstallResult result;
        try {
            result = candidate.preflightCandidates(inputs, admissions);
        } catch (RuntimeException | Error failure) {
            dispatcher = null;
            installedMode = null;
            installedRoute = null;
            throw failure;
        }
        for (Map.Entry<String, String> entry : result.states().entrySet()) {
            STATES.put(entry.getKey(), entry.getValue());
        }
        SMBRuntimeReport.event("module_v2_host_prepared",
                "mode", mode.name().toLowerCase(Locale.ROOT),
                "route", route.name().toLowerCase(Locale.ROOT),
                "prepared", Integer.toString(registrations.size()),
                "targets", Integer.toString(result.approvedTargets().size()));
        return candidate;
    }

    static boolean noteTargetLoadDuringInitialization(String className) {
        if (className == null || className.isBlank()) {
            return false;
        }
        String moduleId = currentLifecycleModuleId;
        if (moduleId != null) {
            PREMATURE_ENTRYPOINT_LOADS.add(moduleId);
            return true;
        }
        SMBRuntimeV2Dispatcher candidate = dispatcher;
        return candidate != null
                && candidate.noteTargetLoadDuringActivation(className);
    }

    static synchronized SMBRuntimeV2Dispatcher.InstallResult activate() {
        if (dispatcher == null) {
            throw new IllegalStateException("protocol 2 host not prepared");
        }
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.activatePrepared();
        for (Map.Entry<String, String> entry : result.states().entrySet()) {
            STATES.put(entry.getKey(), entry.getValue());
        }
        SMBRuntimeReport.event("module_v2_host_ready",
                "mode", installedMode.name().toLowerCase(Locale.ROOT),
                "route", installedRoute.name().toLowerCase(Locale.ROOT),
                "active", Integer.toString(result.activeModules().size()),
                "targets", Integer.toString(result.approvedTargets().size()));
        for (Object exposer : new ArrayList<>(SEEN_EXPOSERS.keySet())) {
            dispatcher.exposeLua(exposer);
        }
        activated = true;
        return result;
    }

    /**
     * One-shot handoff of bridge-supplied instrumentation to the active
     * leaves that carry the signed capability.
     *
     * @return {@code null} when the handoff ran, otherwise the refusal code
     */
    static String grantInstrumentation(Instrumentation instrumentation,
            List<String> granted) {
        SMBRuntimeV2Dispatcher target;
        synchronized (SMBRuntimeModulesV2.class) {
            if (instrumentationGranted) {
                return "already_granted";
            }
            if (!activated || dispatcher == null) {
                return "runtime_not_ready";
            }
            instrumentationGranted = true;
            target = dispatcher;
        }
        // Leaf callbacks run outside the host lock: a leaf that loads game
        // classes here must not contend with Lua exposure or activation.
        granted.addAll(target.grantInstrumentation(instrumentation));
        return null;
    }

    static synchronized SMBRuntimeV2Dispatcher.InstallResult
            rejectAlreadyLoadedTargets(Set<String> loadedInternalNames) {
        if (dispatcher == null) {
            throw new IllegalStateException("protocol 2 host not prepared");
        }
        SMBRuntimeV2Dispatcher.InstallResult result =
                dispatcher.rejectAlreadyLoadedTargets(loadedInternalNames);
        for (Map.Entry<String, String> entry : result.states().entrySet()) {
            STATES.put(entry.getKey(), entry.getValue());
        }
        return result;
    }

    /**
     * Targets another startup agent defined before the Runtime registered.
     * Their owners stay prepared; the caller retransforms each one after
     * activation and reports a refusal through {@link #rejectLoadedTarget}.
     */
    static synchronized Set<String> deferLoadedTargets(
            Set<String> loadedInternalNames) {
        if (dispatcher == null) {
            throw new IllegalStateException("protocol 2 host not prepared");
        }
        Set<String> deferred = dispatcher.deferLoadedTargets(loadedInternalNames);
        if (!deferred.isEmpty()) {
            SMBRuntimeReport.event("module_v2_targets_loaded_before_runtime",
                    "targets", String.join(",", deferred));
        }
        return deferred;
    }

    static void rejectLoadedTarget(String target, String detail) {
        SMBRuntimeV2Dispatcher current;
        synchronized (SMBRuntimeModulesV2.class) {
            current = dispatcher;
        }
        if (current != null) {
            current.rejectLoadedTarget(target, detail);
        }
    }

    static SMBRuntimeV2Dispatcher currentDispatcher() {
        return dispatcher;
    }

    /** Every target some prepared module declared, whatever its state. */
    static synchronized Set<String> declaredTargets() {
        return dispatcher == null ? Set.of() : dispatcher.declaredTargets();
    }

    static synchronized void exposeLua(Object exposer) {
        if (exposer == null) {
            SMBRuntimeReport.error("module_v2_lua_exposer_missing", "null");
            return;
        }
        if (!SEEN_EXPOSERS.containsKey(exposer)
                && SEEN_EXPOSERS.size() >= MAX_EXPOSERS) {
            SMBRuntimeReport.error("module_v2_lua_exposer_limit",
                    Integer.toString(MAX_EXPOSERS));
            return;
        }
        SEEN_EXPOSERS.put(exposer, Boolean.TRUE);
        if (dispatcher != null) {
            dispatcher.exposeLua(exposer);
        }
        reportUndeliveredInstrumentation();
    }

    /**
     * Lua exposure runs with the game up, after every startup agent. A leaf
     * that asked for instrumentation and got none by then names the gap
     * once: no bridge installed, or a launcher that put it in the wrong order.
     */
    private static void reportUndeliveredInstrumentation() {
        if (undeliveredChecked || !activated || dispatcher == null) {
            return;
        }
        undeliveredChecked = true;
        if (instrumentationGranted) {
            return;
        }
        List<String> waiting = dispatcher.activeInstrumentationModules();
        if (waiting.isEmpty()) {
            return;
        }
        undeliveredModules = waiting;
        SMBRuntimeReport.event("instrument_bridge_not_delivered",
                "modules", String.join(",", waiting),
                "mode", installedMode == null ? ""
                        : installedMode.name().toLowerCase(Locale.ROOT));
    }

    /** Leaves reported by {@code instrument_bridge_not_delivered}, for tests. */
    static synchronized List<String> undeliveredInstrumentationModules() {
        return undeliveredModules;
    }

    static synchronized boolean claimsModule(String moduleId) {
        return dispatcher != null && dispatcher.claimsModule(moduleId);
    }

    static synchronized boolean setEnabled(String moduleId, boolean enabled,
            String source) {
        return dispatcher != null
                && dispatcher.setEnabled(moduleId, enabled, source);
    }

    static synchronized String statusSummary() {
        TreeMap<String, String> states = new TreeMap<>(STATES);
        if (dispatcher != null) {
            // A class load can still disable an active module (input
            // mismatch, a failed chain member); the copy taken at activation
            // would keep calling it active. Lock order as in enabledSummary.
            for (Map.Entry<String, String> live
                    : dispatcher.snapshot().states().entrySet()) {
                String copied = states.get(live.getKey());
                if (copied != null && copied.startsWith("active_")
                        && !live.getValue().startsWith("active_")) {
                    states.put(live.getKey(), live.getValue());
                }
            }
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : states.entrySet()) {
            if (!result.isEmpty()) {
                result.append(',');
            }
            result.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return result.toString();
    }

    static synchronized String enabledSummary() {
        return dispatcher == null ? "" : dispatcher.enabledSummary();
    }

    /**
     * Every module that is not running, for the Lua notice: entries
     * {@code moduleId|modId|reason|target} joined by {@code ;}. The reason is
     * one of {@code foreign_piece} (another mod hands the JVM a game class
     * the module does not take), {@code load_order} (another program loaded
     * a class the module changes before the Runtime started),
     * {@code game_version} (the module does not work on this game build),
     * {@code conflict} (two SMB modules collide on a class) or
     * {@code failed}. Modules not meant for this mode are left out.
     */
    static synchronized String issueSummary() {
        TreeMap<String, String> states = new TreeMap<>(STATES);
        Map<String, String> targets = Map.of();
        if (dispatcher != null) {
            for (Map.Entry<String, String> live
                    : dispatcher.snapshot().states().entrySet()) {
                String copied = states.get(live.getKey());
                if (copied != null && copied.startsWith("active_")
                        && !live.getValue().startsWith("active_")) {
                    states.put(live.getKey(), live.getValue());
                }
            }
            targets = dispatcher.issueTargets();
        }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : states.entrySet()) {
            String reason = issueReason(entry.getValue());
            if (reason == null) {
                continue;
            }
            SMBRuntimeModuleDescriptorV2 descriptor =
                    DESCRIPTORS.get(entry.getKey());
            if (!result.isEmpty()) {
                result.append(';');
            }
            result.append(entry.getKey()).append('|')
                    .append(descriptor == null ? "" : descriptor.modId())
                    .append('|').append(reason).append('|')
                    .append(targets.getOrDefault(entry.getKey(), ""));
        }
        for (String left : SMBRuntimeModuleDiscovery.issues()) {
            if (!result.isEmpty()) {
                result.append(';');
            }
            result.append(left);
        }
        return result.toString();
    }

    /** Plain reason of a module state for the Lua notice, or {@code null} when it is no problem. */
    static String issueReason(String state) {
        if (state == null || state.startsWith("active_")
                || state.startsWith("prepared_")
                || state.startsWith("not_selected_")
                || state.equals("selected") || state.equals("loaded")
                || state.equals("verified_not_selected")
                || state.equals("preparing") || state.equals("activating")) {
            return null;
        }
        return switch (state) {
            case "rejected_target_source_unlisted",
                    "rejected_target_point_missing",
                    "rejected_runtime_input_unaccepted",
                    "rejected_runtime_input_mismatch",
                    "rejected_foreign_game_loader" -> "foreign_piece";
            case "rejected_target_already_loaded",
                    "rejected_target_loaded_during_activation" -> "load_order";
            case "rejected_preflight" -> "game_version";
            case "rejected_target_conflict", "rejected_chain_member_failed",
                    "rejected_chain_contract", "rejected_reserved_target",
                    "rejected_protected_target" -> "conflict";
            default -> "failed";
        };
    }

    /**
     * Candidate inputs of every target, base first, and how each module takes
     * each of them. The game JAR entry (or the first class path copy equal to
     * it) is taken by every owner. Any other candidate is taken by an owner
     * whose signed sidecar lists its SHA-256 for that class
     * ({@link SMBRuntimeV2Dispatcher.Admission#SIGNED}), or marks the class
     * {@code structural} ({@link SMBRuntimeV2Dispatcher.Admission#STRUCTURAL},
     * proven in preflight), and by no other owner. Each judgement is reported
     * once per module, class and candidate.
     */
    private static Map<String, List<byte[]>> readCandidateTargets(Path gameJar,
            List<SMBRuntimeV2Dispatcher.Registration> registrations,
            Map<String, Map<String, List<SMBRuntimeV2Dispatcher.Admission>>>
                    admissions) throws IOException {
        Map<String, byte[]> fromJar = readTargets(gameJar,
                registrationTargets(registrations));
        LinkedHashMap<String, List<SMBRuntimeTargetSources.Candidate>> byTarget =
                new LinkedHashMap<>();
        LinkedHashMap<String, List<byte[]>> result = new LinkedHashMap<>();
        for (String target : registrationTargets(registrations)) {
            List<SMBRuntimeTargetSources.Candidate> candidates;
            try {
                candidates = SMBRuntimeTargetSources.candidates(target,
                        fromJar.get(target));
            } catch (IOException exception) {
                byte[] game = fromJar.get(target);
                candidates = game == null ? List.of() : List.of(
                        new SMBRuntimeTargetSources.Candidate(game, "game-jar",
                                SMBRuntimeTargetSources.Kind.GAME));
            }
            byTarget.put(target, candidates);
            ArrayList<byte[]> bytes = new ArrayList<>();
            for (SMBRuntimeTargetSources.Candidate candidate : candidates) {
                bytes.add(candidate.bytes());
            }
            result.put(target, List.copyOf(bytes));
        }
        for (SMBRuntimeV2Dispatcher.Registration registration
                : registrations) {
            String moduleId = registration.descriptor().moduleId();
            SMBRuntimeTargetSources.Alternatives alternatives = null;
            LinkedHashMap<String, List<SMBRuntimeV2Dispatcher.Admission>>
                    moduleAdmissions = new LinkedHashMap<>();
            for (String target : registration.descriptor().targets()) {
                List<SMBRuntimeTargetSources.Candidate> candidates =
                        byTarget.getOrDefault(target, List.of());
                ArrayList<SMBRuntimeV2Dispatcher.Admission> admitted =
                        new ArrayList<>();
                for (int index = 0; index < candidates.size(); index++) {
                    SMBRuntimeTargetSources.Candidate candidate =
                            candidates.get(index);
                    if (candidate.kind() == SMBRuntimeTargetSources.Kind.GAME) {
                        admitted.add(SMBRuntimeV2Dispatcher.Admission.SIGNED);
                        continue;
                    }
                    if (alternatives == null) {
                        alternatives = SMBRuntimeTargetSources.signedAlternatives(
                                registration.module().getClass(), moduleId);
                    }
                    String hash = SMBRuntimeTargetSources.sha256(candidate.bytes());
                    if (alternatives.accepts(target, hash)) {
                        admitted.add(SMBRuntimeV2Dispatcher.Admission.SIGNED);
                        SMBRuntimeReport.event("module_v2_target_source_accepted",
                                "module", moduleId, "class", target,
                                "sha256", hash, "source", candidate.origin(),
                                "list", sidecarLabel(alternatives));
                    } else if (alternatives.structural(target)) {
                        admitted.add(SMBRuntimeV2Dispatcher.Admission.STRUCTURAL);
                        SMBRuntimeReport.event("module_v2_target_source_structural",
                                "module", moduleId, "class", target,
                                "sha256", hash, "source", candidate.origin(),
                                "list", sidecarLabel(alternatives));
                    } else {
                        admitted.add(SMBRuntimeV2Dispatcher.Admission.NONE);
                        SMBRuntimeReport.event("module_v2_target_source_unlisted",
                                "module", moduleId, "class", target,
                                "sha256", hash, "source", candidate.origin(),
                                "v4", alternatives.status(),
                                "runtimeContinues", "true");
                    }
                }
                moduleAdmissions.put(target, List.copyOf(admitted));
            }
            admissions.put(moduleId, moduleAdmissions);
        }
        return Collections.unmodifiableMap(result);
    }

    private static String sidecarLabel(
            SMBRuntimeTargetSources.Alternatives alternatives) {
        return "signed_v5".equals(alternatives.status()) ? "v5" : "v4";
    }

    private static Set<String> registrationTargets(
            List<SMBRuntimeV2Dispatcher.Registration> registrations) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (SMBRuntimeV2Dispatcher.Registration registration
                : registrations) {
            result.addAll(registration.descriptor().targets());
        }
        return result;
    }

    private static boolean consumePrematureEntrypointLoad(String moduleId) {
        return moduleId != null
                && PREMATURE_ENTRYPOINT_LOADS.remove(moduleId);
    }

    private static void rejectTargetLoadedDuringActivation(
            String moduleId, String phase) {
        STATES.put(moduleId,
                "rejected_target_loaded_during_activation");
        SMBRuntimeReport.event("module_v2_rejected",
                "module", moduleId,
                "reason", "target_loaded_during_activation",
                "phase", phase,
                "runtimeContinues", "true");
    }

    private static List<SMBRuntimeModuleDescriptorV2> selectEligible(
            SMBRuntimeMode mode, Set<String> reserved, boolean report) {
        List<SMBRuntimeModuleDescriptorV2> candidates = new ArrayList<>();
        for (SMBRuntimeModuleDescriptorV2 descriptor : DESCRIPTORS.values()) {
            if (!descriptor.supports(mode)) {
                STATES.put(descriptor.moduleId(), "not_selected_"
                        + mode.name().toLowerCase(Locale.ROOT));
                continue;
            }
            if (!Collections.disjoint(descriptor.targets(),
                    SMBRuntimeConstants.PROTECTED_TARGETS)) {
                reject(descriptor.moduleId(), "protected_target", report);
                continue;
            }
            if (!Collections.disjoint(descriptor.targets(), reserved)) {
                reject(descriptor.moduleId(), "reserved_target", report);
                continue;
            }
            candidates.add(descriptor);
        }

        // A target may be shared by any number of chain members, but by at
        // most one legacy owner: legacy leaves require the original bytes.
        LinkedHashMap<String, String> legacyOwners = new LinkedHashMap<>();
        LinkedHashSet<String> conflicted = new LinkedHashSet<>();
        for (SMBRuntimeModuleDescriptorV2 descriptor : candidates) {
            if (descriptor.chainMember()) {
                continue;
            }
            for (String target : descriptor.targets()) {
                String previous = legacyOwners.putIfAbsent(
                        target, descriptor.moduleId());
                if (previous != null
                        && !previous.equals(descriptor.moduleId())) {
                    conflicted.add(previous);
                    conflicted.add(descriptor.moduleId());
                }
            }
        }

        List<SMBRuntimeModuleDescriptorV2> result = new ArrayList<>();
        int availableTargets = Math.max(0,
                MAX_TOTAL_TARGETS - reserved.size());
        LinkedHashSet<String> acceptedTargets = new LinkedHashSet<>();
        for (SMBRuntimeModuleDescriptorV2 descriptor : candidates) {
            if (conflicted.contains(descriptor.moduleId())) {
                reject(descriptor.moduleId(), "target_conflict", report);
                continue;
            }
            LinkedHashSet<String> union = new LinkedHashSet<>(acceptedTargets);
            union.addAll(descriptor.targets());
            if (union.size() > availableTargets) {
                reject(descriptor.moduleId(), "target_limit", report);
                continue;
            }
            result.add(descriptor);
            acceptedTargets = union;
        }
        return List.copyOf(result);
    }

    private static void reject(String moduleId, String reason,
            boolean report) {
        STATES.put(moduleId, "rejected_" + reason);
        if (report) {
            SMBRuntimeReport.event("module_v2_rejected",
                    "module", moduleId, "reason", reason);
        }
    }

    private static Map<String, byte[]> readTargets(Path gameJar,
            Set<String> targets) throws IOException {
        if (targets.isEmpty()) {
            return Map.of();
        }
        if (gameJar == null || !Files.isRegularFile(gameJar)) {
            throw new IOException("game JAR missing");
        }
        LinkedHashMap<String, byte[]> result = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(gameJar.toFile(), true)) {
            for (String target : targets) {
                JarEntry entry = jar.getJarEntry(target + ".class");
                if (entry == null || entry.isDirectory()
                        || entry.getSize() > MAX_CLASS_BYTES) {
                    continue;
                }
                try (InputStream input = jar.getInputStream(entry)) {
                    result.put(target, readLimited(input));
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static byte[] readLimited(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) >= 0) {
            if (count == 0) {
                continue;
            }
            if (output.size() + count > MAX_CLASS_BYTES) {
                throw new IOException("class too large");
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static void ensureConfigured() {
        if (!configured) {
            configure(new String[0]);
        }
    }

    private static void rethrowFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
        if (throwable instanceof Error error
                && "java.lang.ThreadDeath".equals(
                        error.getClass().getName())) {
            throw error;
        }
    }
}
