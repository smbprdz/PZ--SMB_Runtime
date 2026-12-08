package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import se.krka.kahlua.integration.expose.LuaJavaClassExposer;

public final class SMBRuntimeHostSurfaceReportContractTest {
    private static final String MODULE_ID =
            "com.simbaproduz.fixture.servercontrol";

    private SMBRuntimeHostSurfaceReportContractTest() {
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 1, "expected report output path");
        dedicatedSurfaceExposesGenericControl();
        reservedDiagnosticEnvelopeIsAuthoritative(
                Path.of(args[0]).toAbsolutePath().normalize());
        System.out.println("SMB_RUNTIME_DEDICATED_MODULE_CONTROL_PASS");
        System.out.println("SMB_RUNTIME_DIAGNOSTIC_ENVELOPE_PASS");
    }

    private static void dedicatedSurfaceExposesGenericControl()
            throws Exception {
        FixtureModule module = new FixtureModule();
        SMBRuntimeModuleDescriptorV2 descriptor =
                new SMBRuntimeModuleDescriptorV2(
                        MODULE_ID, "SMB_FixtureServerControl", "1.0.0",
                        SMBRuntimeModuleDescriptorV2.PROTOCOL,
                        module.getClass().getName(),
                        SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                        Set.of(SMBRuntimeMode.SERVER),
                        Set.of("fixture.server-control"), Set.of());
        SMBRuntimeV2Dispatcher dispatcher =
                new SMBRuntimeV2Dispatcher(
                        Path.of("fixture-game.jar"), SMBRuntimeMode.SERVER,
                        SMBRuntimeExecutionRoute.INSTRUMENTATION,
                        List.of(new SMBRuntimeV2Dispatcher.Registration(
                                descriptor, module)));
        dispatcher.preflight(Map.of());
        dispatcher.activatePrepared();

        Field dispatcherField =
                SMBRuntimeModulesV2.class.getDeclaredField("dispatcher");
        dispatcherField.setAccessible(true);
        Object previousDispatcher = dispatcherField.get(null);
        dispatcherField.set(null, dispatcher);
        try {
            LuaJavaClassExposer exposer = new LuaJavaClassExposer();
            Class<?> bridgeType = Class.forName(
                    "com.simbaproduz.smbruntime.SMBRuntimeLuaBridge");
            Method installServer =
                    bridgeType.getMethod("installServer", Object.class);
            installServer.invoke(null, exposer);
            installServer.invoke(null, exposer);
            require(exposer.exposureCount() == 1,
                    "server globals were not exposed exactly once");
            Object surface = exposer.exposedSurface();
            require(surface != null, "server surface was not exposed");
            Method control = surface.getClass().getMethod(
                    "setModuleEnabled", String.class, boolean.class,
                    String.class);
            require(hasGlobalLuaName(control,
                            "smbRuntimeSetModuleEnabled"),
                    "generic server activation Lua global is absent");
            require(Boolean.TRUE.equals(control.invoke(
                            surface, MODULE_ID, true, "fixture")),
                    "server surface did not enable protocol 2 module");
            require(module.enabled,
                    "protocol 2 module did not receive enable request");
            require(Boolean.FALSE.equals(control.invoke(
                            surface, MODULE_ID, false, "fixture")),
                    "server surface did not disable protocol 2 module");
            require(!module.enabled,
                    "protocol 2 module did not receive disable request");
            require(module.luaExposures == 1,
                    "server module Lua exposure was duplicated");
        } finally {
            dispatcherField.set(null, previousDispatcher);
        }
    }

    private static boolean hasGlobalLuaName(Method method,
            String expectedName) throws Exception {
        int matches = 0;
        for (Annotation annotation : method.getDeclaredAnnotations()) {
            if (!"se.krka.kahlua.integration.annotations.LuaMethod"
                    .equals(annotation.annotationType().getName())) {
                continue;
            }
            Method name = annotation.annotationType().getMethod("name");
            Method global = annotation.annotationType().getMethod("global");
            if (expectedName.equals(name.invoke(annotation))
                    && Boolean.TRUE.equals(global.invoke(annotation))) {
                matches++;
            }
        }
        return matches == 1;
    }

    private static void reservedDiagnosticEnvelopeIsAuthoritative(
            Path report) throws Exception {
        Files.deleteIfExists(report);
        System.setProperty("smb.runtime.report", report.toString());
        SMBRuntimeReport.initialize("server");
        LinkedHashMap<String, String> fields = new LinkedHashMap<>();
        fields.put("module", "forged_module");
        fields.put("signal", "forged_signal");
        fields.put("schema", "forged_schema");
        fields.put("seq", "forged_seq");
        fields.put("timestamp", "forged_timestamp");
        fields.put("event", "forged_event");
        fields.put("mode", "forged_mode");
        fields.put("thread", "forged_thread");
        fields.put("leafSafe", "kept");
        SMBRuntimeReport.protocol2DiagnosticSink().event(
                "trusted.module", "trusted_signal", fields);

        List<String> lines = Files.readAllLines(report);
        require(lines.size() >= 2,
                "protocol 2 diagnostic was not written");
        String event = lines.get(lines.size() - 1);
        require("smb-runtime-event-v2".equals(value(event, "schema")),
                "leaf replaced report schema");
        require(Long.parseLong(value(event, "seq")) > 0,
                "leaf replaced report sequence");
        Instant.parse(value(event, "timestamp"));
        require("module_v2_event".equals(value(event, "event")),
                "leaf replaced report event");
        require("server".equals(value(event, "mode")),
                "leaf replaced report mode");
        require(Thread.currentThread().getName().equals(
                        value(event, "thread")),
                "leaf replaced report thread");
        require("trusted.module".equals(value(event, "module")),
                "leaf replaced trusted module identity");
        require("trusted_signal".equals(value(event, "signal")),
                "leaf replaced trusted signal");
        require("kept".equals(value(event, "leafSafe")),
                "non-reserved leaf diagnostic was discarded");
        require(!event.contains("forged_"),
                "forged reserved value reached report output");
    }

    private static String value(String json, String key) {
        Pattern pattern = Pattern.compile(
                "\"" + Pattern.quote(key) + "\":\"([^\"]*)\"");
        Matcher matcher = pattern.matcher(json);
        require(matcher.find(), "missing report field: " + key);
        return matcher.group(1);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class FixtureModule implements SMBRuntimeModule {
        private boolean enabled;
        private int luaExposures;

        @Override
        public String moduleId() {
            return MODULE_ID;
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
            return original == null ? null : original.clone();
        }

        @Override
        public void activate(SMBRuntimeModuleContext context) {
        }

        @Override
        public void exposeLua(Object exposer) {
            luaExposures++;
        }

        @Override
        public boolean setEnabled(boolean requested, String source) {
            enabled = requested;
            return enabled;
        }

        @Override
        public boolean isEnabled() {
            return enabled;
        }
    }
}
