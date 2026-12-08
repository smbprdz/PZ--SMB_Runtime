package com.simbaproduz.smbruntime;

import java.lang.instrument.Instrumentation;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class SMBRuntimeAgent {
    private static final String VARIANT = "__VARIANT__";

    private SMBRuntimeAgent() {
    }

    public static void configureModules(String[] descriptors) {
        if (descriptors == null) {
            throw new IllegalArgumentException("descriptors");
        }
    }

    public static void bootstrap(String mode, Instrumentation instrumentation)
            throws Exception {
        ClassLoader loader = SMBRuntimeAgent.class.getClassLoader();
        URI source = SMBRuntimeAgent.class.getProtectionDomain().getCodeSource()
                .getLocation().toURI();
        String result = "variant=" + VARIANT
                + "\nmode=" + mode
                + "\ninstrumentation=" + (instrumentation != null)
                + "\nloader=" + (loader == ClassLoader.getSystemClassLoader()
                        ? "system" : String.valueOf(loader))
                + "\ncodeSource=" + source
                + "\n";
        String sentinel = System.getProperty("smb.runtime.bootstrap.probe", "")
                .trim();
        if (!sentinel.isEmpty()) {
            Files.writeString(Path.of(sentinel), result, StandardCharsets.UTF_8);
        }
        System.out.println("SMB_BOOTSTRAP_PROBE_CORE_LOADED variant=" + VARIANT
                + " mode=" + mode + " loader=system");
    }
}
