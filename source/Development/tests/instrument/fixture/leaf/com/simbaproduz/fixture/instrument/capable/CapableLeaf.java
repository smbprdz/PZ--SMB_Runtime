package com.simbaproduz.fixture.instrument.capable;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeInstrumentationConsumer;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.ProtectionDomain;
import java.util.Set;

/** Bridge suite leaf whose signed manifest carries jvm.instrumentation. */
public final class CapableLeaf implements SMBRuntimeModule,
        SMBRuntimeInstrumentationConsumer {
    private static final String ID = "com.simbaproduz.fixture.instrument.capable";

    @Override
    public String moduleId() {
        return ID;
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
        return null;
    }

    @Override
    public void activate(SMBRuntimeModuleContext context) throws Exception {
        record("activate " + ID + " route=" + context.route());
    }

    @Override
    public void acceptInstrumentation(Instrumentation instrumentation)
            throws Exception {
        boolean[] seen = new boolean[1];
        ClassFileTransformer probe = new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader,
                    String className, Class<?> redefined,
                    ProtectionDomain domain, byte[] buffer) {
                if (redefined == CapableLeaf.class) {
                    seen[0] = true;
                }
                return null;
            }
        };
        instrumentation.addTransformer(probe, true);
        try {
            instrumentation.retransformClasses(CapableLeaf.class);
        } finally {
            instrumentation.removeTransformer(probe);
        }
        record("accept " + ID + " retransformSupported="
                + instrumentation.isRetransformClassesSupported()
                + " retransformed=" + seen[0]);
    }

    private static void record(String line) throws Exception {
        String sentinel = System.getProperty("smb.fixture.sentinel", "");
        if (sentinel.isEmpty()) {
            return;
        }
        Files.writeString(Path.of(sentinel), line + System.lineSeparator(),
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }
}
