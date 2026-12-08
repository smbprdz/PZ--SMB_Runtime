package com.simbaproduz.smbruntime.bootstrap;

import java.lang.instrument.Instrumentation;

public final class SMBRuntimeBootstrapAgent {
    private SMBRuntimeBootstrapAgent() {
    }

    public static void premain(String agentArguments, Instrumentation instrumentation) {
        SMBRuntimeBootstrap.start(instrumentation);
    }
}
