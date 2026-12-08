package com.simbaproduz.smbruntime;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;

public final class SMBRuntimeAgent {
    static final String SIGNED_GAME_NEEDS_REINSTALL =
            "signed_game_requires_reinstall";
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static volatile int ignoredLegacyDescriptors;
    private static volatile boolean clientInstrumentationRoute;

    private SMBRuntimeAgent() {
    }

    public static void premain(String agentArguments, Instrumentation instrumentation) {
        bootstrap(System.getProperty("smb.runtime.mode", "auto"), instrumentation);
    }

    /**
     * Bootstrap-only handoff for descriptors whose detached signatures and JAR
     * hashes were already verified. This must run before {@link #bootstrap}.
     */
    public static void configureModules(String[] encodedDescriptors) {
        if (STARTED.get()) {
            throw new IllegalStateException(
                    "Runtime modules must be configured before startup");
        }
        List<String> protocol2 = new ArrayList<>();
        LinkedHashSet<String> moduleIds = new LinkedHashSet<>();
        if (encodedDescriptors != null) {
            for (String descriptor : encodedDescriptors) {
                String[] fields = descriptor == null
                        ? new String[0] : descriptor.split("\\t", -1);
                if (fields.length < 2) {
                    throw new IllegalStateException(
                            "malformed Runtime module descriptor");
                }
                if (descriptor != null && descriptor.startsWith("v1\t")) {
                    ignoredLegacyDescriptors++;
                } else if (descriptor != null
                        && descriptor.startsWith("v2\t")) {
                    if (!moduleIds.add(fields[1])) {
                        throw new IllegalStateException(
                                "duplicate Runtime module descriptor");
                    }
                    protocol2.add(descriptor);
                } else {
                    throw new IllegalStateException(
                            "unsupported Runtime module descriptor");
                }
            }
        }
        SMBRuntimeModulesV2.configure(protocol2.toArray(String[]::new));
    }

    /**
     * Bootstrap-only handoff of the game profile selected from a verified
     * core manifest. Must run before {@link #bootstrap} or
     * {@link #admitGameProfile}. Bootstraps older than 0.6.0 never call it;
     * the core then admits only its certified profiles.
     */
    public static void configureGameProfile(String status, String gameBuild,
            String gameJarSha256) {
        if (STARTED.get()) {
            throw new IllegalStateException(
                    "Runtime game profile must be configured before startup");
        }
        SMBRuntimeGameProfiles.configure(status, gameBuild, gameJarSha256);
    }

    /**
     * Bootstrap 0.7.0 handoff for the client application loader. That loader
     * never defines a game class; the Runtime starts when the instrumentation
     * bridge hands over the JVM instrumentation, and every game class is then
     * transformed inside its original definition, keeping the signers of a
     * signed game JAR. Must run before admission and before startup.
     */
    public static void configureClientInstrumentationRoute() {
        if (STARTED.get()) {
            throw new IllegalStateException(
                    "Runtime route must be configured before startup");
        }
        clientInstrumentationRoute = true;
    }

    /**
     * Admission for the application class-loader route, where
     * {@link #bootstrap} does not run. A bootstrap older than 0.7.0 defines
     * its targets itself, without the package signers, so a signed game is
     * refused there and the game starts without Runtime.
     *
     * @return {@code null} when admitted, otherwise the no-go code
     */
    public static String admitGameProfile(Path gameJar) {
        try {
            if (!clientInstrumentationRoute
                    && SMBRuntimeGameProfiles.isSignedJar(gameJar)) {
                noGo(SIGNED_GAME_NEEDS_REINSTALL, "bootstrap_offline_route");
                return SIGNED_GAME_NEEDS_REINSTALL;
            }
            String code = SMBRuntimeGameProfiles.admit(gameJar,
                    SMBRuntimeHash.sha256(gameJar));
            if (code != null) {
                noGo(code, SMBRuntimeGameProfiles.lastDetail());
            }
            return code;
        } catch (Exception exception) {
            noGo("game_jar_verification_failed", exception.toString());
            return "game_jar_verification_failed";
        }
    }

    /**
     * Handoff from the optional instrumentation bridge
     * ({@code SMB_Runtime-instrument.jar}). Accepted once, only from the
     * bridge class loaded from a JAR whose digest the core pins, only with
     * retransformation support, and only after the leaves are active. The
     * instrumentation then goes to the active leaves whose signed manifest
     * carries {@code jvm.instrumentation}. Never throws.
     *
     * @return {@code granted:<count>} when the handoff ran, otherwise the
     *         refusal code
     */
    public static String acceptInstrumentation(
            Instrumentation instrumentation) {
        Class<?> caller;
        try {
            caller = StackWalker.getInstance(
                    StackWalker.Option.RETAIN_CLASS_REFERENCE)
                    .getCallerClass();
        } catch (Throwable throwable) {
            caller = null;
        }
        String outcome;
        try {
            outcome = acceptInstrumentationFrom(caller, instrumentation);
        } catch (Throwable throwable) {
            outcome = "bridge_failed";
            try {
                SMBRuntimeReport.event("instrument_bridge_rejected",
                        "reason", outcome,
                        "detail", throwable.getClass().getName());
            } catch (Throwable ignored) {
                // Reporting is best-effort on this startup boundary.
            }
        }
        return outcome;
    }

    private static String acceptInstrumentationFrom(Class<?> caller,
            Instrumentation instrumentation) throws Exception {
        String refusal = null;
        String detail = "";
        if (instrumentation == null) {
            refusal = "instrumentation_missing";
        } else if (caller == null || !SMBRuntimeConstants
                .INSTRUMENT_BRIDGE_CLASS.equals(caller.getName())) {
            refusal = "bridge_untrusted";
            detail = caller == null ? "caller_unknown" : caller.getName();
        } else {
            String digest = bridgeJarDigest(caller);
            if (digest == null || !SMBRuntimeConstants
                    .INSTRUMENT_BRIDGE_JAR_SHA256.contains(digest)) {
                refusal = "bridge_untrusted";
                detail = digest == null ? "code_source_unavailable" : digest;
            } else if (!instrumentation.isRetransformClassesSupported()) {
                refusal = "retransform_unsupported";
            }
        }
        if (refusal != null) {
            SMBRuntimeReport.event("instrument_bridge_rejected",
                    "reason", refusal, "detail", detail);
            SMBRuntimeLateTargets.rejectPending("bridge_" + refusal);
            return refusal;
        }
        if (!clientInstrumentationRoute) {
            SMBRuntimeLateTargets.resolvePending(instrumentation);
        } else {
            SMBRuntimeCoop.rememberBridge(bridgeJar(caller));
        }
        if (clientInstrumentationRoute) {
            refusal = startClientRoute(instrumentation);
            if (refusal != null) {
                SMBRuntimeReport.event("instrument_bridge_rejected",
                        "reason", refusal);
                return refusal;
            }
        }
        List<String> granted = new ArrayList<>();
        refusal = SMBRuntimeModulesV2.grantInstrumentation(instrumentation,
                granted);
        if (refusal != null) {
            SMBRuntimeReport.event("instrument_bridge_rejected",
                    "reason", refusal);
            return refusal;
        }
        SMBRuntimeReport.event("instrument_bridge_accepted",
                "granted", Integer.toString(granted.size()),
                "modules", String.join(",", granted));
        return "granted:" + granted.size();
    }

    private static String bridgeJarDigest(Class<?> bridge) throws Exception {
        Path jar = bridgeJar(bridge);
        return jar == null ? null : SMBRuntimeHash.sha256(jar);
    }

    private static Path bridgeJar(Class<?> bridge) throws Exception {
        java.security.ProtectionDomain domain = bridge.getProtectionDomain();
        java.security.CodeSource source = domain == null
                ? null : domain.getCodeSource();
        java.net.URL location = source == null ? null : source.getLocation();
        if (location == null || !"file".equalsIgnoreCase(
                location.getProtocol())) {
            return null;
        }
        Path jar = Path.of(location.toURI()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(jar)) {
            return null;
        }
        return jar;
    }

    /**
     * Records what the optional native bridge reported about itself, so a
     * launch where the bridge could not hand over instrumentation still
     * leaves a trace in the Runtime report.
     */
    static void reportNativeBridgeStatus() {
        String value;
        try {
            value = System.getenv(
                    SMBRuntimeConstants.INSTRUMENT_BRIDGE_NATIVE_STATUS);
        } catch (Throwable throwable) {
            return;
        }
        if (value == null || value.isEmpty()) {
            return;
        }
        StringBuilder safe = new StringBuilder();
        for (int index = 0; index < value.length() && safe.length() < 128;
                index++) {
            char current = value.charAt(index);
            safe.append(current >= 0x20 && current < 0x7F ? current : '?');
        }
        SMBRuntimeReport.event("instrument_bridge_native",
                "status", safe.toString());
    }

    /**
     * Client start of the bootstrap 0.7.0 route: the same startup as the
     * javaagent route, run with the instrumentation the bridge handed over.
     * The bootstrap already initialized the report and admitted the game.
     *
     * @return {@code null} when Runtime started, otherwise the refusal code
     */
    private static String startClientRoute(Instrumentation instrumentation) {
        if (!STARTED.compareAndSet(false, true)) {
            return "runtime_already_started";
        }
        try {
            start(instrumentation, "client", false);
        } catch (Throwable throwable) {
            noGo("client_route_start_failed", throwable.toString());
        }
        return SMBRuntimeReport.isNoGo() ? "runtime_no_go" : null;
    }

    public static void bootstrap(String requestedMode,
            Instrumentation instrumentation) {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        try {
            start(instrumentation, requestedMode, true);
        } catch (Throwable throwable) {
            // An optional visual extension must never prevent the game from booting.
            System.err.println("[SMB Runtime] startup failed closed: " + throwable);
            try {
                noGo("premain_exception", throwable.toString());
            } catch (Throwable ignored) {
                // Reporting is best-effort on this last-resort boundary.
            }
        }
    }

    private static void start(Instrumentation instrumentation,
            String requestedMode, boolean initializeReport) {
        String mode = resolveMode(requestedMode);
        if (initializeReport) {
            SMBRuntimeReport.initialize(mode);
        }
        if (ignoredLegacyDescriptors != 0) {
            SMBRuntimeReport.event("legacy_descriptors_ignored",
                    "count", Integer.toString(ignoredLegacyDescriptors),
                    "runtimeContinues", "true");
        }

        if ("off".equals(mode)) {
            SMBRuntimeReport.status("off");
            SMBRuntimeReport.event("runtime_disabled");
            return;
        }
        if (!"client".equals(mode) && !"offline".equals(mode)
                && !"server".equals(mode)) {
            noGo("unsupported_mode", mode);
            return;
        }

        Path gameJar = locateGameJar();
        try {
            if (!Files.isRegularFile(gameJar)) {
                noGo("game_jar_missing", gameJar.toString());
                return;
            }
            String actualHash = SMBRuntimeHash.sha256(gameJar);
            String rejection = SMBRuntimeGameProfiles.admit(gameJar,
                    actualHash);
            if (rejection != null) {
                noGo(rejection, SMBRuntimeGameProfiles.lastDetail());
                return;
            }
            SMBRuntimeReport.event("game_jar_verified",
                    "profile", SMBRuntimeGameProfiles.selectedStatus(),
                    "gameBuild", SMBRuntimeGameProfiles.selectedBuild());
        } catch (Exception exception) {
            noGo("game_jar_verification_failed", exception.toString());
            return;
        }

        try {
            boolean server = "server".equals(mode);
            SMBRuntimeMode runtimeMode = server
                    ? SMBRuntimeMode.SERVER : SMBRuntimeMode.CLIENT;
            SMBRuntimeTransformer hostTransformer = server
                    ? SMBRuntimeTransformer.serverBridgeOnly()
                    : new SMBRuntimeTransformer();
            instrumentation.addTransformer(hostTransformer, false);
            SMBRuntimeTargetSources.selectAgentClassRoots(instrumentation);
            if (!server) {
                SMBRuntimeTargetSources.rememberCoopCandidates(gameJar);
            }
            SMBRuntimeModuleDiscovery.recover(instrumentation);
            Set<String> reserved =
                    SMBRuntimeTransformer.targetClasses(server);
            SMBRuntimeV2Dispatcher protocol2 = SMBRuntimeModulesV2.prepare(
                    gameJar, runtimeMode,
                    SMBRuntimeExecutionRoute.INSTRUMENTATION, reserved);
            boolean protocol2TransformerRegistered =
                    protocol2.hasPreparedTargets();
            if (protocol2TransformerRegistered) {
                instrumentation.addTransformer(protocol2, false);
            }
            Set<String> loaded = loadedInternalNames(instrumentation);
            if (loaded.contains(SMBRuntimeConstants.EXPOSER_CLASS)) {
                hookLoadedHostTarget(instrumentation, gameJar, server);
            }
            if (!server && SMBRuntimeCoop.enable(gameJar) == null
                    && loaded.contains(SMBRuntimeConstants.COOP_MASTER_CLASS)) {
                hookLoadedCoopTarget(instrumentation, gameJar);
            }
            LinkedHashSet<String> loadedTargets = new LinkedHashSet<>(
                    SMBRuntimeModulesV2.declaredTargets());
            loadedTargets.retainAll(loaded);
            Set<String> late = SMBRuntimeLateTargets.retransformable(
                    instrumentation, loadedTargets);
            if (late.isEmpty() && server) {
                late = SMBRuntimeLateTargets.awaitingBridge(instrumentation,
                        loadedTargets);
            }
            Set<String> deferred = late.isEmpty() ? Set.of()
                    : SMBRuntimeModulesV2.deferLoadedTargets(late);
            LinkedHashSet<String> stillLoaded = new LinkedHashSet<>(loaded);
            stillLoaded.removeAll(deferred);
            SMBRuntimeV2Dispatcher.InstallResult protocol2Ready =
                    SMBRuntimeModulesV2.rejectAlreadyLoadedTargets(stillLoaded);
            if (protocol2TransformerRegistered) {
                SMBRuntimeReport.event("module_v2_transformer_registered",
                        "mode", server ? "server" : "client",
                        "targets", Integer.toString(protocol2Ready
                                .approvedTargets().size()));
            }
            SMBRuntimeModulesV2.activate();
            SMBRuntimeLateTargets.retransform(instrumentation, deferred);
            reportNativeBridgeStatus();
            SMBRuntimeReport.increment("hostTransformerRegistrations");
            SMBRuntimeReport.status("registered");
            SMBRuntimeReport.event("host_transformer_registered",
                    "mode", server ? "server" : "client",
                    "retransform", "false",
                    "targets", SMBRuntimeConstants.EXPOSER_CLASS);
        } catch (Throwable throwable) {
            noGo("transformer_registration_failed", throwable.toString());
        }
    }

    /**
     * Another startup agent (ZombieBuddy, for one) may run its premain before
     * the bridge and load the host target. The class is already defined with
     * its JAR signers; the hook then enters by retransformation, which keeps
     * them. Only the audited bytes of the admitted game JAR qualify.
     */
    private static void hookLoadedHostTarget(Instrumentation instrumentation,
            Path gameJar, boolean server) {
        String target = SMBRuntimeConstants.EXPOSER_CLASS;
        try {
            if (!instrumentation.isRetransformClassesSupported()) {
                SMBRuntimeReport.error("host_target_loaded_before_registration",
                        target + ":retransform_unsupported");
                return;
            }
            String originalHash;
            try (java.util.jar.JarFile jar = new java.util.jar.JarFile(
                    gameJar.toFile(), false)) {
                java.util.jar.JarEntry entry = jar.getJarEntry(target + ".class");
                if (entry == null) {
                    SMBRuntimeReport.error("host_target_loaded_before_registration",
                            target + ":missing_in_game_jar");
                    return;
                }
                try (java.io.InputStream input = jar.getInputStream(entry)) {
                    originalHash = SMBRuntimeHash.sha256(input.readAllBytes());
                }
            }
            if (!SMBRuntimeGameProfiles.acceptsExposer(originalHash)) {
                SMBRuntimeReport.error("host_target_loaded_before_registration",
                        target + ":exposer_class_hash_mismatch");
                return;
            }
            String binaryName = target.replace('/', '.');
            List<Class<?>> candidates = new ArrayList<>();
            for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
                if (binaryName.equals(loadedClass.getName())) {
                    candidates.add(loadedClass);
                }
            }
            if (candidates.size() != 1
                    || !instrumentation.isModifiableClass(candidates.getFirst())) {
                SMBRuntimeReport.error("host_target_loaded_before_registration",
                        target + ":loaded_" + candidates.size());
                return;
            }
            ClassLoader loader = candidates.getFirst().getClassLoader();
            if (!SMBRuntimeTransformer.isGameDefiningLoader(loader)) {
                SMBRuntimeReport.error("host_transform_rejected",
                        target + ":foreign_game_loader:"
                                + SMBRuntimeTransformer.loaderKind(loader));
                return;
            }
            instrumentation.addTransformer(
                    SMBRuntimeTransformer.lateHook(server), true);
            instrumentation.retransformClasses(candidates.getFirst());
            SMBRuntimeReport.event("host_target_retransformed",
                    "target", target);
        } catch (Throwable throwable) {
            if (throwable instanceof VirtualMachineError error) {
                throw error;
            }
            SMBRuntimeReport.error("host_target_retransform_failed",
                    throwable.getClass().getName());
        }
    }

    /**
     * The Host server launcher was loaded before Runtime registered (another
     * startup agent touched it). Only the audited bytes of the admitted game
     * JAR qualify; the hook then enters by retransformation, like the Lua host
     * target. Any refusal leaves the class untouched and the hosted server
     * starts without Runtime, as before.
     */
    private static void hookLoadedCoopTarget(Instrumentation instrumentation,
            Path gameJar) {
        String target = SMBRuntimeConstants.COOP_MASTER_CLASS;
        try {
            if (!instrumentation.isRetransformClassesSupported()) {
                SMBRuntimeReport.event("coop_transform_rejected",
                        "reason", "retransform_unsupported");
                return;
            }
            String originalHash;
            try (java.util.jar.JarFile jar = new java.util.jar.JarFile(
                    gameJar.toFile(), false)) {
                java.util.jar.JarEntry entry = jar.getJarEntry(target + ".class");
                if (entry == null) {
                    SMBRuntimeReport.event("coop_transform_rejected",
                            "reason", "missing_in_game_jar");
                    return;
                }
                try (java.io.InputStream input = jar.getInputStream(entry)) {
                    originalHash = SMBRuntimeHash.sha256(input.readAllBytes());
                }
            }
            if (!SMBRuntimeGameProfiles.acceptsCoopMaster(originalHash)) {
                SMBRuntimeReport.event("coop_transform_rejected",
                        "reason", "coop_master_class_hash_mismatch");
                return;
            }
            String binaryName = target.replace('/', '.');
            List<Class<?>> candidates = new ArrayList<>();
            for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
                if (binaryName.equals(loadedClass.getName())) {
                    candidates.add(loadedClass);
                }
            }
            if (candidates.size() != 1
                    || !instrumentation.isModifiableClass(candidates.getFirst())) {
                SMBRuntimeReport.event("coop_transform_rejected",
                        "reason", "loaded_" + candidates.size());
                return;
            }
            ClassLoader loader = candidates.getFirst().getClassLoader();
            if (!SMBRuntimeTransformer.isGameDefiningLoader(loader)) {
                SMBRuntimeReport.event("coop_transform_rejected",
                        "reason", "foreign_game_loader:"
                                + SMBRuntimeTransformer.loaderKind(loader));
                return;
            }
            instrumentation.addTransformer(
                    SMBRuntimeTransformer.lateCoopHook(), true);
            instrumentation.retransformClasses(candidates.getFirst());
            SMBRuntimeReport.event("coop_target_retransformed",
                    "target", target);
        } catch (Throwable throwable) {
            if (throwable instanceof VirtualMachineError error) {
                throw error;
            }
            SMBRuntimeReport.event("coop_transform_rejected",
                    "reason", "retransform_failed_"
                            + throwable.getClass().getSimpleName());
        }
    }

    private static String resolveMode(String requestedMode) {
        String command = System.getProperty("sun.java.command", "")
                .toLowerCase(Locale.ROOT);
        // A dedicated server is always renderer-free, even if a stale launcher
        // argument explicitly asks for client mode.
        if (command.contains("zombie.network.gameserver")) {
            return "server";
        }
        String configured = (requestedMode == null ? "auto" : requestedMode)
                .trim().toLowerCase(Locale.ROOT);
        if (!"auto".equals(configured)) {
            return configured;
        }
        return "client";
    }

    private static Path locateGameJar() {
        String configured = System.getProperty("smb.runtime.gameJar", "").trim();
        if (!configured.isEmpty()) {
            return Path.of(configured).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.dir", "."), "projectzomboid.jar")
                .toAbsolutePath().normalize();
    }

    private static Set<String> loadedInternalNames(
            Instrumentation instrumentation) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (Class<?> loaded : instrumentation.getAllLoadedClasses()) {
            result.add(loaded.getName().replace('.', '/'));
        }
        return Set.copyOf(result);
    }

    private static void noGo(String reason, String detail) {
        SMBRuntimeReport.increment("noGo");
        SMBRuntimeReport.status("no_go");
        SMBRuntimeReport.error(reason, detail);
    }
}
