package com.simbaproduz.smbruntime.api.v2;

import java.lang.instrument.Instrumentation;

/**
 * Optional protocol 2 extension for a leaf that needs JVM instrumentation.
 *
 * <p>Ordinary leaves never receive instrumentation: the module context still
 * omits it. The host calls {@link #acceptInstrumentation(Instrumentation)} at
 * most once per process, only when all of these hold:</p>
 * <ul>
 * <li>the player installed the optional SMB Runtime instrumentation bridge;</li>
 * <li>the bridge JAR that hands the instrumentation over matches a digest
 * pinned in the core;</li>
 * <li>the leaf is active;</li>
 * <li>the leaf's signed manifest lists {@link #CAPABILITY} in
 * {@code capabilities}, and in {@code requiredCapabilities} so that cores
 * without this extension refuse the leaf at bootstrap.</li>
 * </ul>
 *
 * <p>The call happens on the JVM startup thread before the game's main class
 * runs. An exception thrown here is reported for the leaf only; the game
 * continues.</p>
 */
public interface SMBRuntimeInstrumentationConsumer {
    /** Signed capability that allows the host to hand over instrumentation. */
    String CAPABILITY = "jvm.instrumentation";

    /**
     * Receives the JVM instrumentation exactly once.
     *
     * @param instrumentation retransform-capable JVM instrumentation
     */
    void acceptInstrumentation(Instrumentation instrumentation) throws Exception;
}
