package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class SMBRuntimeInstrumentationOrderContractTest {
    private static final List<String> EVENTS = new ArrayList<>();
    private static boolean protocol2Registered;
    private static boolean protocol2Retransform;
    private static boolean scanSawProtocol2;

    private SMBRuntimeInstrumentationOrderContractTest() {
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 1, "expected client or server mode");
        String mode = args[0];
        require("client".equals(mode) || "server".equals(mode),
                "unsupported fixture mode");
        Path fixtureGameJar = Files.createTempFile(
                "smb-runtime-instrumentation-order-", ".jar");
        try {
            System.setProperty("smb.runtime.gameJar",
                    fixtureGameJar.toString());
            SMBRuntimeAgent.bootstrap(mode, instrumentation());
            require(protocol2Registered,
                    "protocol 2 transformer was not registered");
            require(!protocol2Retransform,
                    "protocol 2 transformer requested retransformation");
            require(scanSawProtocol2,
                    "loaded-class scan ran before protocol 2 registration");
            require(orderOf("protocol2_add") < orderOf("loaded_scan"),
                    "protocol 2 registration did not precede loaded scan");
            require(orderOf("loaded_scan") < orderOf("reject_loaded"),
                    "loaded scan did not precede rejection");
            require(orderOf("reject_loaded") < orderOf("activate"),
                    "activation did not follow loaded-target rejection");
            require(orderOf("loaded_scan") < orderOf("late_scan")
                            && orderOf("late_scan") < orderOf("reject_loaded"),
                    "targets loaded before the Runtime were not sorted out"
                            + " before rejection");
            require(orderOf("agent_roots") < orderOf("module_discovery")
                            && orderOf("module_discovery") < orderOf("prepare"),
                    "modules past the bootstrap's listing cut did not join"
                            + " before the modules were prepared");
            require(orderOf("activate") < orderOf("late_retransform"),
                    "targets loaded before the Runtime were retransformed"
                            + " before activation");
            System.out.println(
                    "SMB_RUNTIME_INSTRUMENTATION_ORDER_PASS mode=" + mode);
        } finally {
            Files.deleteIfExists(fixtureGameJar);
        }
    }

    static void record(String event) {
        EVENTS.add(event);
    }

    private static Instrumentation instrumentation() {
        InvocationHandler handler =
                SMBRuntimeInstrumentationOrderContractTest::invokeInstrumentation;
        return Instrumentation.class.cast(Proxy.newProxyInstance(
                SMBRuntimeInstrumentationOrderContractTest.class
                        .getClassLoader(),
                new Class<?>[] {Instrumentation.class}, handler));
    }

    private static Object invokeInstrumentation(Object proxy, Method method,
            Object[] args) {
        String name = method.getName();
        if ("addTransformer".equals(name)) {
            ClassFileTransformer transformer =
                    ClassFileTransformer.class.cast(args[0]);
            boolean canRetransform = args.length > 1
                    && Boolean.TRUE.equals(args[1]);
            if (transformer instanceof SMBRuntimeV2Dispatcher) {
                protocol2Registered = true;
                protocol2Retransform = canRetransform;
                record("protocol2_add");
            } else {
                record("core_add");
            }
            return null;
        }
        if ("getAllLoadedClasses".equals(name)) {
            scanSawProtocol2 = protocol2Registered;
            record("loaded_scan");
            return new Class<?>[0];
        }
        if ("toString".equals(name)) {
            return "FixtureInstrumentation";
        }
        Class<?> result = method.getReturnType();
        if (!result.isPrimitive()) {
            return null;
        }
        if (result == boolean.class) {
            return false;
        }
        if (result == byte.class) {
            return (byte) 0;
        }
        if (result == short.class) {
            return (short) 0;
        }
        if (result == int.class) {
            return 0;
        }
        if (result == long.class) {
            return 0L;
        }
        if (result == float.class) {
            return 0.0F;
        }
        if (result == double.class) {
            return 0.0D;
        }
        if (result == char.class) {
            return '\0';
        }
        return null;
    }

    private static int orderOf(String event) {
        int index = EVENTS.indexOf(event);
        require(index >= 0, "missing instrumentation event: " + event);
        return index;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message + " events=" + EVENTS);
        }
    }
}

final class SMBRuntimeConstants {
    static final String EXPECTED_GAME_JAR_SHA256 = "fixture";
    static final String EXPOSER_CLASS = "fixture/Exposer";
    static final String ISO_DEAD_BODY_CLASS = "fixture/DeadBody";
    static final String GAME_SERVER_CLASS = "fixture/GameServer";
    static final String INSTRUMENT_BRIDGE_CLASS = "fixture.Bridge";
    static final Set<String> INSTRUMENT_BRIDGE_JAR_SHA256 = Set.of("fixture");
    static final String INSTRUMENT_BRIDGE_NATIVE_STATUS =
            "SMB_RUNTIME_INSTRUMENT_BRIDGE_FIXTURE";
    static final String COOP_MASTER_CLASS = "fixture/CoopMaster";

    private SMBRuntimeConstants() {
    }
}

final class SMBRuntimeCoop {
    private SMBRuntimeCoop() {
    }

    static String enable(Path gameJar) {
        return "fixture";
    }

    static void rememberBridge(Path bridgeJar) {
    }
}

final class SMBRuntimeTargetSources {
    private SMBRuntimeTargetSources() {
    }

    static void selectAgentClassRoots(Instrumentation instrumentation) {
        SMBRuntimeInstrumentationOrderContractTest.record("agent_roots");
    }

    static void rememberCoopCandidates(Path gameJar) {
    }
}

final class SMBRuntimeModuleDiscovery {
    private SMBRuntimeModuleDiscovery() {
    }

    static void recover(Instrumentation instrumentation) {
        SMBRuntimeInstrumentationOrderContractTest.record("module_discovery");
    }
}

final class SMBRuntimeLateTargets {
    private SMBRuntimeLateTargets() {
    }

    static Set<String> retransformable(Instrumentation instrumentation,
            Set<String> loadedTargets) {
        SMBRuntimeInstrumentationOrderContractTest.record("late_scan");
        return Set.of();
    }

    static void retransform(Instrumentation instrumentation,
            Set<String> deferred) {
        SMBRuntimeInstrumentationOrderContractTest.record("late_retransform");
    }

    static Set<String> awaitingBridge(Instrumentation instrumentation,
            Set<String> loadedTargets) {
        return Set.of();
    }

    static void resolvePending(Instrumentation instrumentation) {
    }

    static void rejectPending(String reason) {
    }
}

final class SMBRuntimeHash {
    private SMBRuntimeHash() {
    }

    static String sha256(Path path) {
        return "fixture";
    }

    static String sha256(byte[] bytes) {
        return "fixture";
    }
}

final class SMBRuntimeGameProfiles {
    private SMBRuntimeGameProfiles() {
    }

    static void configure(String status, String gameBuild,
            String gameJarSha256) {
    }

    static String admit(Path gameJar, String actualHash) {
        return null;
    }

    static String lastDetail() {
        return "";
    }

    static String selectedStatus() {
        return "certified";
    }

    static String selectedBuild() {
        return "fixture";
    }

    static boolean isSignedJar(Path gameJar) {
        return false;
    }

    static boolean acceptsExposer(String classHash) {
        return true;
    }

    static boolean acceptsCoopMaster(String classHash) {
        return true;
    }
}

final class SMBRuntimeReport {
    private SMBRuntimeReport() {
    }

    static void initialize(String mode) {
    }

    static void status(String value) {
    }

    static void event(String event, String... fields) {
    }

    static long increment(String name) {
        return 1L;
    }

    static void error(String code, String detail) {
    }

    static boolean isNoGo() {
        return false;
    }
}

final class SMBRuntimeTransformer implements ClassFileTransformer {
    static SMBRuntimeTransformer serverBridgeOnly() {
        return new SMBRuntimeTransformer();
    }

    static SMBRuntimeTransformer lateHook(boolean server) {
        return new SMBRuntimeTransformer();
    }

    static SMBRuntimeTransformer lateCoopHook() {
        return new SMBRuntimeTransformer();
    }

    static boolean isGameDefiningLoader(ClassLoader loader) {
        return true;
    }

    static String loaderKind(ClassLoader loader) {
        return "fixture";
    }

    static Set<String> targetClasses(boolean server) {
        return Set.of(server ? "fixture/ServerCore" : "fixture/ClientCore");
    }

    @Override
    public byte[] transform(ClassLoader loader, String className,
            Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
            byte[] classfileBuffer) throws IllegalClassFormatException {
        return null;
    }
}

final class SMBRuntimeModules {
    private SMBRuntimeModules() {
    }

    static void configure(String[] descriptors) {
    }

    static void rejectReservedTargets(Set<String> reserved) {
    }

    static void installClientModules(Instrumentation instrumentation,
            Path gameJar) {
    }

    static Set<String> offlineTargets() {
        return Set.of();
    }
}

final class SMBRuntimeModulesV2 {
    private static SMBRuntimeV2Dispatcher dispatcher;

    private SMBRuntimeModulesV2() {
    }

    static void configure(String[] descriptors) {
    }

    static SMBRuntimeV2Dispatcher prepare(Path gameJar, SMBRuntimeMode mode,
            SMBRuntimeExecutionRoute route, Set<String> reserved) {
        SMBRuntimeInstrumentationOrderContractTest.record("prepare");
        dispatcher = new SMBRuntimeV2Dispatcher();
        return dispatcher;
    }

    static SMBRuntimeV2Dispatcher.InstallResult rejectAlreadyLoadedTargets(
            Set<String> loadedInternalNames) {
        SMBRuntimeInstrumentationOrderContractTest.record("reject_loaded");
        return new SMBRuntimeV2Dispatcher.InstallResult(
                Set.of("fixture/Protocol2Target"));
    }

    static Set<String> declaredTargets() {
        return Set.of("fixture/Protocol2Target");
    }

    static Set<String> deferLoadedTargets(Set<String> loaded) {
        SMBRuntimeInstrumentationOrderContractTest.record("defer_loaded");
        return Set.of();
    }

    static SMBRuntimeV2Dispatcher.InstallResult activate() {
        SMBRuntimeInstrumentationOrderContractTest.record("activate");
        return new SMBRuntimeV2Dispatcher.InstallResult(
                Set.of("fixture/Protocol2Target"));
    }

    static String grantInstrumentation(Instrumentation instrumentation,
            List<String> granted) {
        return "runtime_not_ready";
    }
}

final class SMBRuntimeV2Dispatcher implements ClassFileTransformer {
    static final class InstallResult {
        private final Set<String> approvedTargets;

        InstallResult(Set<String> approvedTargets) {
            this.approvedTargets =
                    Set.copyOf(new LinkedHashSet<>(approvedTargets));
        }

        Set<String> approvedTargets() {
            return approvedTargets;
        }
    }

    boolean hasPreparedTargets() {
        return true;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className,
            Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
            byte[] classfileBuffer) throws IllegalClassFormatException {
        return null;
    }
}
