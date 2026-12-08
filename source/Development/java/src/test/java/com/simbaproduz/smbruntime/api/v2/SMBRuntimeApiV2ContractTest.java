package com.simbaproduz.smbruntime.api.v2;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Neutral contract fixture for the protocol 2 public boundary.
 *
 * <p>This test deliberately contains no game, product, renderer or
 * instrumentation dependency. It is compiled by the Runtime gate outside the
 * product integration suites.</p>
 */
public final class SMBRuntimeApiV2ContractTest {
    private SMBRuntimeApiV2ContractTest() {
    }

    public static void main(String[] args) throws Exception {
        testContextNormalizesAndExposesOnlyClosedTypes();
        testLifecycleOrderAndScopedServices();
        testNullContractsFailClosed();
        testInstrumentationIsAnOptionalSeparateContract();
        System.out.println("SMB_RUNTIME_API_V2_CONTRACT_PASS");
    }

    /**
     * Instrumentation reaches a leaf only through the optional consumer
     * contract; the module, context and host services still never carry it.
     */
    private static void testInstrumentationIsAnOptionalSeparateContract()
            throws Exception {
        require(!SMBRuntimeInstrumentationConsumer.class.isAssignableFrom(
                        SMBRuntimeModule.class)
                        && !SMBRuntimeModule.class.isAssignableFrom(
                                SMBRuntimeInstrumentationConsumer.class),
                "instrumentation contract is not separate");
        require("jvm.instrumentation".equals(
                        SMBRuntimeInstrumentationConsumer.CAPABILITY),
                "instrumentation capability name changed");
        Method[] methods = SMBRuntimeInstrumentationConsumer.class
                .getDeclaredMethods();
        require(methods.length == 1
                        && "acceptInstrumentation".equals(methods[0].getName())
                        && methods[0].getParameterCount() == 1
                        && "java.lang.instrument.Instrumentation".equals(
                                methods[0].getParameterTypes()[0].getName())
                        && methods[0].getReturnType() == void.class,
                "instrumentation consumer shape changed");
        for (Class<?> type : List.of(SMBRuntimeHostServices.class,
                SMBRuntimeModuleContext.class)) {
            for (Method method : type.getMethods()) {
                require(!"java.lang.instrument.Instrumentation".equals(
                                method.getReturnType().getName()),
                        "instrumentation leaked through " + type.getName());
                for (Class<?> parameter : method.getParameterTypes()) {
                    require(!"java.lang.instrument.Instrumentation".equals(
                                    parameter.getName()),
                            "instrumentation leaked through "
                                    + type.getName());
                }
            }
        }
    }

    private static void testContextNormalizesAndExposesOnlyClosedTypes()
            throws Exception {
        for (RecordComponent component
                : SMBRuntimeModuleContext.class.getRecordComponents()) {
            Class<?> type = component.getType();
            require(type == Path.class
                    || type == SMBRuntimeMode.class
                    || type == SMBRuntimeExecutionRoute.class
                    || type == SMBRuntimeHostServices.class,
                    "unexpected context type: " + type.getName());
        }
        for (Method method : SMBRuntimeModule.class.getMethods()) {
            for (Class<?> parameter : method.getParameterTypes()) {
                require(!"java.lang.instrument.Instrumentation".equals(
                                parameter.getName()),
                        "protocol 2 leaks Instrumentation");
                require(!parameter.getName().startsWith("zombie."),
                        "protocol 2 leaks game type");
            }
        }
        Path relative = Path.of(".", "game.jar");
        RecordingServices services = new RecordingServices();
        SMBRuntimeModuleContext context = new SMBRuntimeModuleContext(
                relative, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, services);
        require(context.gameJar().isAbsolute(), "game path is not normalized");
        require(context.isClient() && !context.isServer(),
                "client mode helper mismatch");
        require(context.isOffline() && !context.isInstrumentation(),
                "offline route helper mismatch");
    }

    private static void testLifecycleOrderAndScopedServices() throws Exception {
        RecordingServices services = new RecordingServices();
        FixtureModule module = new FixtureModule(services);
        Path gameJar = Path.of("fixture-game.jar").toAbsolutePath();
        SMBRuntimeModuleContext context = new SMBRuntimeModuleContext(
                gameJar, SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, services);
        module.prepare(context);
        byte[] original = new byte[] {1, 2, 3};
        byte[] transformed = module.transformClass("fixture/Target", original);
        module.activate(context);

        require(module.calls.equals(List.of("prepare", "transform", "activate")),
                "lifecycle order mismatch: " + module.calls);
        require(transformed != original, "transform retained caller array");
        require(transformed[0] == 2 && transformed[2] == 4,
                "deterministic fixture output mismatch");
        require(module.targetClasses().equals(Set.of("fixture/Target")),
                "fixture target declaration mismatch");
        services.reportEvent("contract_pass", "mode", "server");
        services.reportError("none", "none");
        require(services.events.size() == 1, "event scope mismatch");
        require(services.errors.size() == 1, "error scope mismatch");
    }

    private static void testNullContractsFailClosed() {
        RecordingServices services = new RecordingServices();
        expectNull(() -> new SMBRuntimeModuleContext(
                null, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, services));
        expectNull(() -> new SMBRuntimeModuleContext(
                Path.of("game.jar"), null,
                SMBRuntimeExecutionRoute.OFFLINE, services));
        expectNull(() -> new SMBRuntimeModuleContext(
                Path.of("game.jar"), SMBRuntimeMode.CLIENT,
                null, services));
        expectNull(() -> new SMBRuntimeModuleContext(
                Path.of("game.jar"), SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.OFFLINE, null));
    }

    private static void expectNull(Runnable action) {
        try {
            action.run();
        } catch (NullPointerException expected) {
            return;
        }
        throw new AssertionError("null contract did not fail closed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class RecordingServices
            implements SMBRuntimeHostServices {
        private final List<String> events = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();

        @Override
        public int apiVersion() {
            return API_VERSION;
        }

        @Override
        public String sha256(Path path) throws IOException {
            return "fixture-path";
        }

        @Override
        public String sha256(byte[] bytes) {
            return "fixture-bytes";
        }

        @Override
        public void reportEvent(String event, String... fields) {
            events.add(event);
        }

        @Override
        public void reportError(String code, String detail) {
            errors.add(code + ":" + detail);
        }
    }

    private static final class FixtureModule implements SMBRuntimeModule {
        private final RecordingServices services;
        private final List<String> calls = new ArrayList<>();

        private FixtureModule(RecordingServices services) {
            this.services = services;
        }

        @Override
        public String moduleId() {
            return "com.simbaproduz.fixture.contract";
        }

        @Override
        public Set<String> targetClasses() {
            return Set.of("fixture/Target");
        }

        @Override
        public void prepare(SMBRuntimeModuleContext context) {
            require(context.hostServices() == services,
                    "module service scope changed");
            require(context.isServer(), "server mode not propagated");
            calls.add("prepare");
        }

        @Override
        public byte[] transformClass(String internalName, byte[] original) {
            require("fixture/Target".equals(internalName),
                    "unexpected target dispatched");
            calls.add("transform");
            byte[] copy = original.clone();
            for (int index = 0; index < copy.length; index++) {
                copy[index]++;
            }
            return copy;
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
            require(context.isInstrumentation(),
                    "instrumentation route not propagated");
            calls.add("activate");
        }
    }
}
