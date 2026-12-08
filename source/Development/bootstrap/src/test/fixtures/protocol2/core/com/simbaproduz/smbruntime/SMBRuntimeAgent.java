package com.simbaproduz.smbruntime;

import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Base64;

/** Neutral core probe for the signed protocol 2 bootstrap boundary. */
public final class SMBRuntimeAgent {
    private static volatile String[] descriptors = new String[0];

    private SMBRuntimeAgent() {
    }

    public static void configureModules(String[] received) {
        if (received == null) {
            throw new IllegalArgumentException("received");
        }
        descriptors = received.clone();
    }

    public static void bootstrap(String mode, Instrumentation instrumentation)
            throws Exception {
        if (instrumentation == null) {
            throw new IllegalArgumentException("instrumentation");
        }
        String sentinel = System.getProperty(
                "smb.runtime.protocol2.probe", "").trim();
        if (sentinel.isEmpty()) {
            throw new IllegalStateException("probe path is missing");
        }
        String[] snapshot = descriptors.clone();
        StringBuilder evidence = new StringBuilder()
                .append("schema=smb-runtime-protocol2-core-probe-v1\n")
                .append("mode=").append(mode).append('\n')
                .append("instrumentation=true\n")
                .append("descriptorCount=").append(snapshot.length)
                .append('\n');
        for (int index = 0; index < snapshot.length; index++) {
            String encoded = Base64.getEncoder().encodeToString(
                    snapshot[index].getBytes(StandardCharsets.UTF_8));
            evidence.append("descriptor.").append(index)
                    .append(".base64=").append(encoded).append('\n');
        }
        Path output = Path.of(sentinel).toAbsolutePath().normalize();
        Path parent = output.getParent();
        if (parent == null) {
            throw new IllegalStateException("probe parent is missing");
        }
        Files.createDirectories(parent);
        Files.writeString(output, evidence, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE);
        System.out.println("SMB_RUNTIME_PROTOCOL2_CORE_PROBE_PASS"
                + " mode=" + mode
                + " descriptors=" + snapshot.length);
    }
}
