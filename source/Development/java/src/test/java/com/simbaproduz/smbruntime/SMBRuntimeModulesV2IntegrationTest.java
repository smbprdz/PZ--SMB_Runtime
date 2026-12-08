package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.MethodModel;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Process-isolated integration fixture for the protocol 2 module host. */
public final class SMBRuntimeModulesV2IntegrationTest {
    private static final String TARGET = "zombie/fixture/Target";

    private SMBRuntimeModulesV2IntegrationTest() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException("scenario and game JAR required");
        }
        String scenario = args[0];
        Path gameJar = Path.of(args[1]).toAbsolutePath().normalize();
        switch (scenario) {
            case "client" -> runClient(gameJar);
            case "server" -> runServer(gameJar);
            case "filter" -> runModeFilter(gameJar);
            case "reserved" -> runReservedTarget(gameJar);
            case "isolation" -> runInvalidLeafIsolation(gameJar);
            case "conflict-before-load" -> runConflictBeforeLoad(gameJar);
            case "early-lua" -> runEarlyLua(gameJar);
            case "target-limit-isolation" -> runTargetLimitIsolation(gameJar);
            case "getter-snapshot" -> runGetterSnapshot(gameJar);
            case "offline-retry" -> runOfflineRetry(gameJar);
            case "duplicate-protocol2-id" -> runDuplicateProtocol2Id();
            case "instrumentation-not-delivered" ->
                    runInstrumentationNotDelivered(gameJar);
            case "instrumentation-delivered" ->
                    runInstrumentationDelivered(gameJar);
            case "chain-shared" -> runChainShared(gameJar);
            case "chain-unique-limit" -> runChainUniqueLimit();
            case "status-after-mismatch" -> runStatusAfterMismatch(gameJar);
            case "lifecycle-error-console" ->
                    runLifecycleErrorConsole(gameJar);
            case "window-reason-console" -> runWindowReasonConsole(gameJar);
            default -> throw new IllegalArgumentException(
                    "unknown scenario: " + scenario);
        }
        System.out.println("SMB_RUNTIME_MODULES_V2_INTEGRATION_PASS "
                + scenario);
    }

    private static void runClient(Path gameJar) throws Exception {
        String descriptor = descriptor(
                "com.simbaproduz.fixture.client",
                "SMB_FixtureClient",
                ClientModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, Set.of());
        SMBRuntimeModulesV2.activate();
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require(result.activeModules().contains(
                        "com.simbaproduz.fixture.client"),
                "client fixture not active");
        require(result.approvedTargets().equals(Set.of(TARGET)),
                "client target not approved");
        byte[] original = readTarget(gameJar);
        require(Arrays.equals(original,
                        dispatcher.transformClass(TARGET, original)),
                "client transform output mismatch");
    }

    private static void runServer(Path gameJar) {
        String descriptor = descriptor(
                "com.simbaproduz.fixture.server",
                "SMB_FixtureServer",
                ServerModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        SMBRuntimeModulesV2.activate();
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require(result.activeModules().contains(
                        "com.simbaproduz.fixture.server"),
                "server fixture not active");
        require(result.approvedTargets().isEmpty(),
                "server runtime-abi fixture gained target");
    }

    private static void prepareInstrumentationLeaf(Path gameJar) {
        String descriptor = new SMBRuntimeModuleDescriptorV2(
                "com.simbaproduz.fixture.server", "SMB_FixtureServer", "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                ServerModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER),
                Set.of("fixture.integration", "jvm.instrumentation"),
                Set.of()).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeModulesV2.prepare(gameJar, SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        SMBRuntimeModulesV2.activate();
    }

    /** A leaf that asked for instrumentation and got none is named once. */
    private static void runInstrumentationNotDelivered(Path gameJar) {
        prepareInstrumentationLeaf(gameJar);
        SMBRuntimeModulesV2.exposeLua(new Object());
        require(SMBRuntimeModulesV2.undeliveredInstrumentationModules()
                        .equals(java.util.List.of("com.simbaproduz.fixture.server")),
                "undelivered instrumentation was not named");
        SMBRuntimeModulesV2.exposeLua(new Object());
        require(SMBRuntimeModulesV2.undeliveredInstrumentationModules()
                        .size() == 1,
                "undelivered instrumentation named more than once");
    }

    /** After a grant, Lua exposure stays silent. */
    private static void runInstrumentationDelivered(Path gameJar) {
        prepareInstrumentationLeaf(gameJar);
        java.lang.instrument.Instrumentation fake =
                (java.lang.instrument.Instrumentation) java.lang.reflect.Proxy
                        .newProxyInstance(
                                SMBRuntimeModulesV2IntegrationTest.class
                                        .getClassLoader(),
                                new Class<?>[] {
                                    java.lang.instrument.Instrumentation.class},
                                (proxy, method, arguments) ->
                                        method.getReturnType() == boolean.class
                                                ? Boolean.TRUE : null);
        java.util.List<String> granted = new java.util.ArrayList<>();
        require(SMBRuntimeModulesV2.grantInstrumentation(fake, granted) == null,
                "grant refused");
        SMBRuntimeModulesV2.exposeLua(new Object());
        require(SMBRuntimeModulesV2.undeliveredInstrumentationModules()
                        .isEmpty(),
                "delivered instrumentation reported as missing");
    }

    private static void runModeFilter(Path gameJar) {
        String client = descriptor(
                "com.simbaproduz.fixture.client",
                "SMB_FixtureClient",
                ClientModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        String server = descriptor(
                "com.simbaproduz.fixture.server",
                "SMB_FixtureServer",
                ServerModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        SMBRuntimeAgent.configureModules(new String[] {client, server});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        SMBRuntimeModulesV2.activate();
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require(result.activeModules().equals(
                        Set.of("com.simbaproduz.fixture.server")),
                "mode filter selected client leaf on server");
        require(!ClientModule.constructed,
                "client entrypoint was loaded on server");
    }

    private static void runReservedTarget(Path gameJar) {
        String descriptor = descriptor(
                "com.simbaproduz.fixture.reserved",
                "SMB_FixtureReserved",
                ClientModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, Set.of(TARGET));
        SMBRuntimeModulesV2.activate();
        require(dispatcher.snapshot().activeModules().isEmpty(),
                "reserved target module activated");
        require(!ClientModule.constructed,
                "reserved target entrypoint was loaded");
    }

    private static void runInvalidLeafIsolation(Path gameJar) {
        String valid = descriptor(
                "com.simbaproduz.fixture.server",
                "SMB_FixtureValid",
                ServerModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        String invalid = descriptor(
                "com.simbaproduz.fixture.invalid",
                "SMB_FixtureInvalid",
                InvalidModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        SMBRuntimeAgent.configureModules(new String[] {valid, invalid});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        SMBRuntimeModulesV2.activate();
        require(dispatcher.snapshot().activeModules().equals(
                        Set.of("com.simbaproduz.fixture.server")),
                "invalid leaf disabled valid leaf");
        require(SMBRuntimeModulesV2.statusSummary().contains(
                        "com.simbaproduz.fixture.invalid=failed_load"),
                "invalid leaf diagnostic missing");
    }

    private static void runConflictBeforeLoad(Path gameJar) {
        String first = descriptor(
                "com.simbaproduz.fixture.conflict-first",
                "SMB_FixtureConflictFirst",
                ConflictFirstModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        String second = descriptor(
                "com.simbaproduz.fixture.conflict-second",
                "SMB_FixtureConflictSecond",
                ConflictSecondModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {first, second});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        SMBRuntimeModulesV2.activate();
        require(dispatcher.snapshot().activeModules().isEmpty(),
                "conflicting leaves activated");
        require(!ConflictFirstModule.constructed
                        && !ConflictSecondModule.constructed,
                "conflicting entrypoint initialized before arbitration");
    }

    private static void runEarlyLua(Path gameJar) {
        String descriptor = descriptor(
                "com.simbaproduz.fixture.early-lua",
                "SMB_FixtureEarlyLua", EarlyLuaModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        Object exposer = new Object();
        SMBRuntimeModulesV2.exposeLua(exposer);
        SMBRuntimeModulesV2.prepare(gameJar, SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        SMBRuntimeModulesV2.activate();
        SMBRuntimeModulesV2.exposeLua(exposer);
        require(EarlyLuaModule.luaExposures == 1,
                "early Lua Exposer was lost or exposed twice");
    }

    private static void runDuplicateProtocol2Id() {
        String first = descriptor(
                "com.simbaproduz.fixture.same-id",
                "SMB_FixtureSameIdFirst", ServerModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        String second = descriptor(
                "com.simbaproduz.fixture.same-id",
                "SMB_FixtureSameIdSecond", ServerModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER), Set.of()).encode();
        try {
            SMBRuntimeAgent.configureModules(
                    new String[] {first, second});
            throw new AssertionError(
                    "duplicate protocol 2 module ID was accepted");
        } catch (IllegalStateException expected) {
            require(expected.getMessage().contains("duplicate"),
                    "duplicate module ID failed for an unexpected reason");
        }
    }

    private static void runTargetLimitIsolation(Path gameJar) {
        Class<?>[] entrypoints = {
                LimitModule1.class, LimitModule2.class, LimitModule3.class,
                LimitModule4.class, LimitModule5.class
        };
        String[] descriptors = new String[entrypoints.length];
        for (int index = 0; index < entrypoints.length; index++) {
            int group = index + 1;
            descriptors[index] = descriptor(
                    "com.simbaproduz.fixture.limit-" + group,
                    "SMB_FixtureLimit" + group,
                    entrypoints[index].getName(),
                    SMBRuntimeModuleDescriptorV2.TRANSFORM,
                    Set.of(SMBRuntimeMode.CLIENT),
                    limitTargets(group)).encode();
        }
        SMBRuntimeAgent.configureModules(descriptors);
        require(SMBRuntimeModulesV2.targetsForMode(
                        SMBRuntimeMode.CLIENT, Set.of()).size() == 256,
                "offline target declaration exceeded the host limit");
        SMBRuntimeModulesV2.prepare(gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, Set.of());
        require(!LimitModuleBase.constructed[3]
                        && !LimitModuleBase.constructed[4]
                        && !LimitModuleBase.constructed[5],
                "target limit overflow entrypoint was initialized");
        String status = SMBRuntimeModulesV2.statusSummary();
        for (int group = 3; group <= 5; group++) {
            require(status.contains("com.simbaproduz.fixture.limit-" + group
                            + "=rejected_target_limit"),
                    "target limit rejection status missing: " + status);
        }
    }

    private static void runGetterSnapshot(Path gameJar) {
        String moduleId = "com.simbaproduz.fixture.getter-snapshot";
        String descriptor = descriptor(
                moduleId, "SMB_FixtureGetterSnapshot",
                UnstableGetterModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, Set.of());
        SMBRuntimeModulesV2.activate();
        require(dispatcher.snapshot().activeModules().contains(moduleId),
                "stable getter snapshot did not activate");
        require(UnstableGetterModule.moduleIdCalls == 1
                        && UnstableGetterModule.targetCalls == 1,
                "entrypoint identity getters were queried more than once");
    }

    private static void runOfflineRetry(Path gameJar) {
        String descriptor = descriptor(
                "com.simbaproduz.fixture.offline-retry",
                "SMB_FixtureOfflineRetry",
                OfflineRetryModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.CLIENT), Set.of()).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeOfflineDispatcher dispatcher =
                new SMBRuntimeOfflineDispatcher();
        try {
            dispatcher.activateModules(null);
            throw new AssertionError("invalid offline activation succeeded");
        } catch (IllegalArgumentException expected) {
        }
        require(dispatcher.activateModules(gameJar),
                "offline activation did not retry");
        require(OfflineRetryModule.activations == 1,
                "offline retry returned success without activation");
    }

    private static void runChainShared(Path gameJar) throws Exception {
        String legacy = descriptor(
                "com.simbaproduz.fixture.chain-legacy",
                "SMB_FixtureChainLegacy", ChainLegacyModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        String second = chainDescriptor(
                "com.simbaproduz.fixture.chain-a-second",
                "SMB_FixtureChainSecond", ChainSecondModule.class.getName(),
                Set.of(TARGET)).encode();
        String first = chainDescriptor(
                "com.simbaproduz.fixture.chain-b-first",
                "SMB_FixtureChainFirst", ChainFirstModule.class.getName(),
                Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(
                new String[] {legacy, second, first});
        require(SMBRuntimeModulesV2.targetsForMode(SMBRuntimeMode.CLIENT,
                        Set.of()).equals(Set.of(TARGET)),
                "shared chain target was not declared once");
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, Set.of());
        SMBRuntimeModulesV2.activate();
        SMBRuntimeV2Dispatcher.InstallResult result = dispatcher.snapshot();
        require(result.activeModules().equals(Set.of(
                        "com.simbaproduz.fixture.chain-legacy",
                        "com.simbaproduz.fixture.chain-a-second",
                        "com.simbaproduz.fixture.chain-b-first")),
                "legacy and chain members did not all activate: "
                        + SMBRuntimeModulesV2.statusSummary());
        byte[] original = readTarget(gameJar);
        List<String> names = new ArrayList<>();
        for (MethodModel method : ClassFile.of().parse(
                dispatcher.transformClass(TARGET, original)).methods()) {
            names.add(method.methodName().stringValue());
        }
        require(names.subList(names.size() - 3, names.size()).equals(
                        List.of("chainLegacy", "chainFirst", "chainSecond")),
                "host chain order mismatch: " + names);
    }

    private static void runChainUniqueLimit() {
        // A and B fill the 256-target budget; C shares A's targets and only
        // fits because shared chain targets count once; D adds new targets.
        String[] descriptors = {
            chainDescriptor("com.simbaproduz.fixture.chain-limit-a",
                    "SMB_FixtureChainLimitA", LimitModule1.class.getName(),
                    limitTargets(1)).encode(),
            chainDescriptor("com.simbaproduz.fixture.chain-limit-b",
                    "SMB_FixtureChainLimitB", LimitModule2.class.getName(),
                    limitTargets(2)).encode(),
            chainDescriptor("com.simbaproduz.fixture.chain-limit-c",
                    "SMB_FixtureChainLimitC", LimitModule3.class.getName(),
                    limitTargets(1)).encode(),
            chainDescriptor("com.simbaproduz.fixture.chain-limit-d",
                    "SMB_FixtureChainLimitD", LimitModule4.class.getName(),
                    limitTargets(3)).encode()
        };
        SMBRuntimeAgent.configureModules(descriptors);
        require(SMBRuntimeModulesV2.targetsForMode(
                        SMBRuntimeMode.CLIENT, Set.of()).size() == 256,
                "shared chain targets were not counted once");
        String status = SMBRuntimeModulesV2.statusSummary();
        require(status.contains(
                        "com.simbaproduz.fixture.chain-limit-d=rejected_target_limit")
                        && !status.contains("chain-limit-a=rejected")
                        && !status.contains("chain-limit-b=rejected")
                        && !status.contains("chain-limit-c=rejected"),
                "unique target limit status mismatch: " + status);
    }

    /**
     * Revisao 3 (A3): a module disabled by a class load after activation
     * (here an input mismatch) no longer shows active in the status, and
     * the refusal decided inside the class load stays out of the console.
     */
    private static void runStatusAfterMismatch(Path gameJar) throws Exception {
        String descriptor = descriptor(
                "com.simbaproduz.fixture.client",
                "SMB_FixtureClient",
                ClientModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {descriptor});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, Set.of());
        SMBRuntimeModulesV2.activate();
        require(SMBRuntimeModulesV2.statusSummary().contains(
                        "com.simbaproduz.fixture.client=active_client"),
                "client fixture not active: "
                        + SMBRuntimeModulesV2.statusSummary());
        byte[] different = readTarget(gameJar);
        different[different.length - 1] ^= 1;
        String console = captureConsole(() -> require(
                dispatcher.transformClass(TARGET, different) == null,
                "runtime mismatch returned bytes"));
        String status = SMBRuntimeModulesV2.statusSummary();
        require(status.contains("com.simbaproduz.fixture.client="
                        + "rejected_runtime_input_mismatch"),
                "status still shows the disabled module: " + status);
        require(!SMBRuntimeModulesV2.enabledSummary().contains(
                        "com.simbaproduz.fixture.client"),
                "enabled summary still lists the disabled module");
        require(!console.contains("runtime_input_mismatch"),
                "a class load wrote the refusal to the console: " + console);
        System.out.println("status=" + status);
    }

    /**
     * Revisao 3 (A3 and A6): a chain anchor conflict decided in preflight
     * reaches the console with the class, the members before it and the
     * cause.
     */
    private static void runLifecycleErrorConsole(Path gameJar) {
        String legacy = descriptor(
                "com.simbaproduz.fixture.chain-legacy",
                "SMB_FixtureChainLegacy", ChainLegacyModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT), Set.of(TARGET)).encode();
        String picky = chainDescriptor(
                "com.simbaproduz.fixture.chain-picky",
                "SMB_FixtureChainPicky", ChainPickyModule.class.getName(),
                Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {legacy, picky});
        String console = captureConsole(() -> {
            SMBRuntimeModulesV2.prepare(gameJar, SMBRuntimeMode.CLIENT,
                    SMBRuntimeExecutionRoute.OFFLINE, Set.of());
            SMBRuntimeModulesV2.activate();
        });
        String errorLine = null;
        for (String line : console.split("\\R")) {
            if (line.contains("\"module_v2_error\"")
                    && line.contains("\"chain_anchor_conflict\"")) {
                errorLine = line;
            }
        }
        require(errorLine != null
                        && errorLine.contains(
                        "\"module\":\"com.simbaproduz.fixture.chain-picky\"")
                        && errorLine.contains(TARGET
                        + " after com.simbaproduz.fixture.chain-legacy: "
                        + "IllegalStateException: fixture anchor not found"),
                "anchor conflict reason did not reach the console: "
                        + console);
        String status = SMBRuntimeModulesV2.statusSummary();
        require(status.contains(
                        "com.simbaproduz.fixture.chain-legacy=active_client")
                        && status.contains("com.simbaproduz.fixture.chain-picky="
                        + "rejected_target_conflict"),
                "anchor conflict status mismatch: " + status);
        System.out.println("console=" + errorLine);
    }

    /**
     * Revisao 3 (A3): a member's target defined while a legacy leaf
     * activates is explained on the console (which class, with which
     * modules) when the member is refused on the lifecycle thread. Both
     * refusals are the inherited rule measured in A1, unchanged here.
     */
    private static void runWindowReasonConsole(Path gameJar) throws Exception {
        String loader = descriptor(
                "com.simbaproduz.fixture.window-loader",
                "SMB_FixtureWindowLoader", WindowLoaderModule.class.getName(),
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.CLIENT), Set.of()).encode();
        String member = chainDescriptor(
                "com.simbaproduz.fixture.chain-b-first",
                "SMB_FixtureChainFirst", ChainFirstModule.class.getName(),
                Set.of(TARGET)).encode();
        SMBRuntimeAgent.configureModules(new String[] {loader, member});
        WindowLoaderModule.original = readTarget(gameJar);
        WindowLoaderModule.dispatcher = SMBRuntimeModulesV2.prepare(gameJar,
                SMBRuntimeMode.CLIENT, SMBRuntimeExecutionRoute.OFFLINE,
                Set.of());
        String console = captureConsole(SMBRuntimeModulesV2::activate);
        require(WindowLoaderModule.defined == null
                        && WindowLoaderModule.ran,
                "the member target got bytes before the member activated");
        String signal = null;
        for (String line : console.split("\\R")) {
            if (line.contains("\"target_defined_without_module\"")) {
                signal = line;
            }
        }
        require(signal != null
                        && signal.contains(
                        "\"module\":\"com.simbaproduz.fixture.chain-b-first\"")
                        && signal.contains("\"target\":\"" + TARGET + "\""),
                "target defined without module did not reach the console: "
                        + console);
        require(console.contains("\"code\":\"target_loaded_during_activation\""),
                "activation refusal did not reach the console: " + console);
        String status = SMBRuntimeModulesV2.statusSummary();
        require(status.contains("com.simbaproduz.fixture.chain-b-first="
                        + "rejected_target_loaded_during_activation"),
                "member defined without its transform stayed active: "
                        + status);
        System.out.println("console=" + signal);
        System.out.println("status=" + status);
    }

    /** Runs {@code action} with {@code System.out} captured. */
    private static String captureConsole(Runnable action) {
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream buffer =
                new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(buffer, true,
                java.nio.charset.StandardCharsets.UTF_8));
        try {
            action.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static SMBRuntimeModuleDescriptorV2 chainDescriptor(
            String moduleId, String modId, String entrypoint,
            Set<String> targets) {
        return new SMBRuntimeModuleDescriptorV2(
                moduleId, modId, "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                entrypoint, SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT),
                Set.of("fixture.integration",
                        SMBRuntimeModuleDescriptorV2.CHAIN_CAPABILITY),
                targets);
    }

    private static byte[] withMarker(byte[] original, String marker) {
        return ClassFile.of().transformClass(ClassFile.of().parse(original),
                ClassTransform.endHandler(builder -> builder.withMethod(marker,
                        MethodTypeDesc.of(ConstantDescs.CD_void),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                        method -> method.withCode(CodeBuilder::return_))));
    }

    private abstract static class ChainMarkerModule
            implements SMBRuntimeModule {
        private final String moduleId;
        private final String marker;
        private final int order;

        ChainMarkerModule(String moduleId, String marker, int order) {
            this.moduleId = moduleId;
            this.marker = marker;
            this.order = order;
        }

        @Override
        public String moduleId() {
            return moduleId;
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of(TARGET);
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return withMarker(original, marker);
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }

        @Override
        public int chainOrder() {
            return order;
        }

        @Override
        public boolean acceptsTransformedInput() {
            return order > 0;
        }
    }

    public static final class ChainLegacyModule extends ChainMarkerModule {
        public ChainLegacyModule() {
            super("com.simbaproduz.fixture.chain-legacy", "chainLegacy", 0);
        }
    }

    public static final class ChainFirstModule extends ChainMarkerModule {
        public ChainFirstModule() {
            super("com.simbaproduz.fixture.chain-b-first", "chainFirst", 10);
        }
    }

    public static final class ChainSecondModule extends ChainMarkerModule {
        public ChainSecondModule() {
            super("com.simbaproduz.fixture.chain-a-second", "chainSecond", 20);
        }
    }

    /** A member whose anchor disappears after the legacy owner's change. */
    public static final class ChainPickyModule extends ChainMarkerModule {
        public ChainPickyModule() {
            super("com.simbaproduz.fixture.chain-picky", "chainPicky", 30);
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            for (MethodModel method
                    : ClassFile.of().parse(original).methods()) {
                if (method.methodName().equalsString("chainLegacy")) {
                    throw new IllegalStateException(
                            "fixture anchor not found");
                }
            }
            return super.transformClass(internalName, original);
        }
    }

    /**
     * A legacy leaf whose activation makes the JVM define a member's target,
     * simulated by handing the class to the dispatcher as a load would.
     */
    public static final class WindowLoaderModule implements SMBRuntimeModule {
        private static volatile SMBRuntimeV2Dispatcher dispatcher;
        private static volatile byte[] original;
        private static volatile byte[] defined;
        private static volatile boolean ran;

        public WindowLoaderModule() {
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.window-loader";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] input) {
            return null;
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            defined = dispatcher.transformClass(TARGET, original);
            ran = true;
        }
    }

    private static Set<String> limitTargets(int group) {
        LinkedHashSet<String> targets = new LinkedHashSet<>();
        for (int index = 0; index < 128; index++) {
            targets.add("zombie/fixture/limit" + group + "/T" + index);
        }
        return Set.copyOf(targets);
    }

    private static SMBRuntimeModuleDescriptorV2 descriptor(
            String moduleId, String modId, String entrypoint,
            String compatibilityMode, Set<SMBRuntimeMode> modes,
            Set<String> targets) {
        return new SMBRuntimeModuleDescriptorV2(
                moduleId, modId, "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                entrypoint, compatibilityMode, modes,
                Set.of("fixture.integration"), targets);
    }

    private static byte[] readTarget(Path gameJar) throws Exception {
        try (java.util.jar.JarFile jar =
                     new java.util.jar.JarFile(gameJar.toFile(), true);
             java.io.InputStream input = jar.getInputStream(
                     jar.getJarEntry(TARGET + ".class"))) {
            return input.readAllBytes();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static final class ClientModule implements SMBRuntimeModule {
        private static boolean constructed;

        public ClientModule() {
            constructed = true;
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.client";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of(TARGET);
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            require(context.isClient(), "client mode missing");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    public static final class ServerModule implements SMBRuntimeModule {
        public ServerModule() {
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.server";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            require(context.isServer(), "server mode missing");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            throw new AssertionError("runtime-abi transform was invoked");
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    public static final class ConflictFirstModule
            implements SMBRuntimeModule {
        private static boolean constructed;

        public ConflictFirstModule() {
            constructed = true;
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.conflict-first";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of(TARGET);
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    public static final class ConflictSecondModule
            implements SMBRuntimeModule {
        private static boolean constructed;

        public ConflictSecondModule() {
            constructed = true;
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.conflict-second";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of(TARGET);
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    public static final class EarlyLuaModule implements SMBRuntimeModule {
        private static int luaExposures;

        public EarlyLuaModule() {
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.early-lua";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            throw new AssertionError("runtime-abi transform was invoked");
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }

        @Override
        public void exposeLua(Object exposer) {
            luaExposures++;
        }
    }

    public static final class InvalidModule implements SMBRuntimeModule {
        public InvalidModule() {
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.wrong";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original;
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    private abstract static class LimitModuleBase
            implements SMBRuntimeModule {
        private static final boolean[] constructed = new boolean[6];
        private final int group;

        LimitModuleBase(int group) {
            this.group = group;
            constructed[group] = true;
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.limit-" + group;
        }

        @Override
        public Set<String> targetClasses() {
            return limitTargets(group);
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    public static final class LimitModule1 extends LimitModuleBase {
        public LimitModule1() {
            super(1);
        }
    }

    public static final class LimitModule2 extends LimitModuleBase {
        public LimitModule2() {
            super(2);
        }
    }

    public static final class LimitModule3 extends LimitModuleBase {
        public LimitModule3() {
            super(3);
        }
    }

    public static final class LimitModule4 extends LimitModuleBase {
        public LimitModule4() {
            super(4);
        }
    }

    public static final class LimitModule5 extends LimitModuleBase {
        public LimitModule5() {
            super(5);
        }
    }

    public static final class UnstableGetterModule
            implements SMBRuntimeModule {
        private static int moduleIdCalls;
        private static int targetCalls;

        public UnstableGetterModule() {
        }

        @Override
        public String moduleId() {
            moduleIdCalls++;
            if (moduleIdCalls > 1) {
                throw new IllegalStateException("moduleId queried twice");
            }
            return "com.simbaproduz.fixture.getter-snapshot";
        }

        @Override
        public Set<String> targetClasses() {
            targetCalls++;
            if (targetCalls > 1) {
                throw new IllegalStateException("targets queried twice");
            }
            return Set.of(TARGET);
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            return original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }
    }

    public static final class OfflineRetryModule
            implements SMBRuntimeModule {
        private static int activations;

        public OfflineRetryModule() {
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.offline-retry";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            throw new AssertionError("runtime-abi transform was invoked");
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            activations++;
        }
    }
}
