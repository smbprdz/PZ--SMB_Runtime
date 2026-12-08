package com.simbaproduz.smbruntime;

import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.integration.expose.LuaJavaClassExposer;

public final class SMBRuntimeLuaBridge {
    private static final SMBRuntimeLuaBridge CLIENT_SURFACE =
            new SMBRuntimeLuaBridge();
    private static final ServerSurface SERVER_SURFACE = new ServerSurface();
    private static final Object INSTALL_LOCK = new Object();
    private static LuaJavaClassExposer installedClientExposer;
    private static LuaJavaClassExposer installedServerExposer;

    private SMBRuntimeLuaBridge() {
    }

    public static void installClient(Object rawExposer) {
        install(rawExposer, false);
    }

    public static void installServer(Object rawExposer) {
        install(rawExposer, true);
    }

    private static void install(Object rawExposer, boolean server) {
        if (!(rawExposer instanceof LuaJavaClassExposer exposer)) {
            SMBRuntimeReport.error(server
                            ? "server_bridge_exposer_type"
                            : "lua_bridge_exposer_type",
                    rawExposer == null ? "null"
                            : rawExposer.getClass().getName());
            return;
        }
        synchronized (INSTALL_LOCK) {
            LuaJavaClassExposer installed = server
                    ? installedServerExposer : installedClientExposer;
            if (installed == exposer) {
                SMBRuntimeModulesV2.exposeLua(exposer);
                return;
            }
            try {
                exposer.exposeGlobalFunctions(
                        server ? SERVER_SURFACE : CLIENT_SURFACE);
                SMBRuntimeModulesV2.exposeLua(exposer);
                if (server) {
                    installedServerExposer = exposer;
                } else {
                    installedClientExposer = exposer;
                }
                SMBRuntimeReport.bridgeInstalled(server);
            } catch (Throwable throwable) {
                rethrowFatal(throwable);
                SMBRuntimeReport.error(server
                                ? "server_bridge_install"
                                : "lua_bridge_install",
                        throwable.toString());
            }
        }
    }

    @LuaMethod(name = "smbRuntimeGetStatus", global = true)
    public String getStatus() {
        return SMBRuntimeReport.getStatusJson();
    }

    @LuaMethod(name = "smbRuntimeSetModuleEnabled", global = true)
    public boolean setModuleEnabled(String moduleId, boolean enabled,
            String source) {
        return SMBRuntimeModulesV2.setEnabled(moduleId, enabled, source);
    }

    @LuaMethod(name = "smbRuntimeLocalUtcOffsetMs", global = true)
    public double localUtcOffsetMs(double epochMs) {
        return offsetMs(epochMs);
    }

    public static final class ServerSurface {
        private ServerSurface() {
        }

        @LuaMethod(name = "smbRuntimeGetStatus", global = true)
        public String getStatus() {
            return SMBRuntimeReport.getStatusJson();
        }

        @LuaMethod(name = "smbRuntimeSetModuleEnabled", global = true)
        public boolean setModuleEnabled(String moduleId, boolean enabled,
                String source) {
            return SMBRuntimeModulesV2.setEnabled(
                    moduleId, enabled, source);
        }

        @LuaMethod(name = "smbRuntimeLocalUtcOffsetMs", global = true)
        public double localUtcOffsetMs(double epochMs) {
            return offsetMs(epochMs);
        }
    }

    private static double offsetMs(double epochMs) {
        long at = Double.isNaN(epochMs) || Double.isInfinite(epochMs)
                ? System.currentTimeMillis()
                : (long) epochMs;
        return java.util.TimeZone.getDefault().getOffset(at);
    }

    private static void rethrowFatal(Throwable throwable) {
        for (Throwable current = throwable; current != null;
                current = current.getCause()) {
            if (current instanceof VirtualMachineError error) {
                throw error;
            }
            if (current instanceof Error error
                    && "java.lang.ThreadDeath".equals(
                            error.getClass().getName())) {
                throw error;
            }
        }
    }
}
