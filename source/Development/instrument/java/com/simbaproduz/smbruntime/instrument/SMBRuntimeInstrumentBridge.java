package com.simbaproduz.smbruntime.instrument;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Method;

/**
 * Optional SMB Runtime instrumentation bridge.
 *
 * <p>Started by the JVM as a startup agent, either through the native bridge
 * ({@code -agentpath:SMB_Runtime-instrument.dll}, the Steam launcher route)
 * or directly ({@code -javaagent:SMB_Runtime-instrument.jar}, the route of a
 * launcher that runs {@code java.exe}). It only hands the JVM instrumentation
 * to the SMB Runtime core, which decides what to do with it. It never throws:
 * an exception from a premain would stop the JVM.</p>
 */
public final class SMBRuntimeInstrumentBridge {
    private static final String CORE_AGENT =
            "com.simbaproduz.smbruntime.SMBRuntimeAgent";

    private SMBRuntimeInstrumentBridge() {
    }

    public static void premain(String arguments,
            Instrumentation instrumentation) {
        String outcome;
        try {
            Class<?> core = Class.forName(CORE_AGENT, true,
                    ClassLoader.getSystemClassLoader());
            Method accept = core.getMethod("acceptInstrumentation",
                    Instrumentation.class);
            outcome = String.valueOf(accept.invoke(null, instrumentation));
        } catch (ClassNotFoundException exception) {
            outcome = "core_absent";
        } catch (NoSuchMethodException exception) {
            outcome = "core_without_bridge_contract";
        } catch (Throwable throwable) {
            outcome = "bridge_failed:" + throwable.getClass().getName();
        }
        try {
            System.err.println("[SMB Runtime] instrument bridge: " + outcome);
        } catch (Throwable ignored) {
            // Nothing else may escape a premain.
        }
    }
}
