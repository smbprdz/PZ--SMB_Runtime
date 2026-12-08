package com.simbaproduz.smbruntime;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Build-only proof of generic protocol 2 leaf lifecycle and late Lua exposure. */
public final class SMBRuntimeModuleHostProbe {
    private SMBRuntimeModuleHostProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) {
            throw new IllegalArgumentException("Expected game JAR path.");
        }
        SMBRuntimeAgent.configureModules(new String[] {
            descriptor(
                    "com.simbaproduz.fixture.alpha",
                    "SMB_FixtureAlpha",
                    FirstModule.class.getName(),
                    "fixture.alpha"),
            descriptor(
                    "com.simbaproduz.fixture.beta",
                    "SMB_FixtureBeta",
                    SecondModule.class.getName(),
                    "fixture.beta")
        });

        Object earlyExposer = new Object();
        SMBRuntimeModulesV2.exposeLua(earlyExposer);
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                Path.of(arguments[0]),
                SMBRuntimeMode.SERVER,
                SMBRuntimeExecutionRoute.INSTRUMENTATION,
                Set.of());
        SMBRuntimeModulesV2.activate();
        SMBRuntimeModulesV2.exposeLua(earlyExposer);

        require(dispatcher.snapshot().activeModules().equals(Set.of(
                        "com.simbaproduz.fixture.alpha",
                        "com.simbaproduz.fixture.beta")),
                "generic leaves did not activate");
        require(FirstModule.PREPARES.get() == 1
                        && SecondModule.PREPARES.get() == 1
                        && FirstModule.ACTIVATIONS.get() == 1
                        && SecondModule.ACTIVATIONS.get() == 1,
                "leaf lifecycle counters mismatch");
        require(FirstModule.LUA_EXPOSURES.get() == 1
                        && SecondModule.LUA_EXPOSURES.get() == 1,
                "late Lua exposure was lost or duplicated");
        require(SMBRuntimeModulesV2.setEnabled(
                        "com.simbaproduz.fixture.alpha", true, "probe")
                        && SMBRuntimeModulesV2.setEnabled(
                        "com.simbaproduz.fixture.beta", true, "probe"),
                "generic activation gate failed");

        boolean duplicateRejected = false;
        try {
            SMBRuntimeOfflineDispatcher.requireUniqueTargets(
                    new String[] {"zombie/fixture/Collision"},
                    new String[] {"zombie/fixture/Collision"});
        } catch (IllegalStateException expected) {
            duplicateRejected = true;
        }
        require(duplicateRejected, "duplicate target was accepted");
        require(!SMBRuntimeModulesV2.statusSummary().contains("TreeScale")
                        && !SMBRuntimeModulesV2.statusSummary().contains("Tattoo"),
                "generic host contains a product registry");
        System.out.println(
                "SMB_RUNTIME_MODULE_HOST_PROBE_PASS modules=2 "
                        + "lateLua=true duplicateRejected=true");
    }

    private static String descriptor(
            String moduleId,
            String modId,
            String entrypoint,
            String capability) {
        return new SMBRuntimeModuleDescriptorV2(
                moduleId,
                modId,
                "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL,
                entrypoint,
                SMBRuntimeModuleDescriptorV2.RUNTIME_ABI,
                Set.of(SMBRuntimeMode.SERVER),
                Set.of(capability),
                Set.of()).encode();
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private abstract static class FixtureModule implements SMBRuntimeModule {
        private final String moduleId;
        private boolean enabled;

        FixtureModule(String moduleId) {
            this.moduleId = moduleId;
        }

        @Override
        public final String moduleId() {
            return moduleId;
        }

        @Override
        public final Set<String> targetClasses() {
            return Set.of();
        }

        @Override
        public final void prepare(SMBRuntimeModuleContext context) {
            require(context.isServer() && context.isInstrumentation(),
                    "fixture mode or route mismatch");
            prepareCount().incrementAndGet();
        }

        @Override
        public final byte[] transformClass(
                String internalName, byte[] original) {
            return null;
        }

        @Override
        public final void activate(SMBRuntimeModuleContext context) {
            activationCount().incrementAndGet();
        }

        @Override
        public final void exposeLua(Object exposer) {
            luaExposureCount().incrementAndGet();
        }

        @Override
        public final boolean setEnabled(boolean requested, String source) {
            enabled = requested;
            return enabled;
        }

        @Override
        public final boolean isEnabled() {
            return enabled;
        }

        abstract AtomicInteger prepareCount();

        abstract AtomicInteger activationCount();

        abstract AtomicInteger luaExposureCount();
    }

    public static final class FirstModule extends FixtureModule {
        static final AtomicInteger PREPARES = new AtomicInteger();
        static final AtomicInteger ACTIVATIONS = new AtomicInteger();
        static final AtomicInteger LUA_EXPOSURES = new AtomicInteger();

        public FirstModule() {
            super("com.simbaproduz.fixture.alpha");
        }

        @Override
        AtomicInteger prepareCount() {
            return PREPARES;
        }

        @Override
        AtomicInteger activationCount() {
            return ACTIVATIONS;
        }

        @Override
        AtomicInteger luaExposureCount() {
            return LUA_EXPOSURES;
        }
    }

    public static final class SecondModule extends FixtureModule {
        static final AtomicInteger PREPARES = new AtomicInteger();
        static final AtomicInteger ACTIVATIONS = new AtomicInteger();
        static final AtomicInteger LUA_EXPOSURES = new AtomicInteger();

        public SecondModule() {
            super("com.simbaproduz.fixture.beta");
        }

        @Override
        AtomicInteger prepareCount() {
            return PREPARES;
        }

        @Override
        AtomicInteger activationCount() {
            return ACTIVATIONS;
        }

        @Override
        AtomicInteger luaExposureCount() {
            return LUA_EXPOSURES;
        }
    }
}
