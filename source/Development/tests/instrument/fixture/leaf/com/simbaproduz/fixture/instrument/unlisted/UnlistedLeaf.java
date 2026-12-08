package com.simbaproduz.fixture.instrument.unlisted;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;

/**
 * Bridge suite leaf whose v4 manifest lists a hash the running game class
 * does not have; the bootstrap must skip it and never load it.
 */
public final class UnlistedLeaf implements SMBRuntimeModule {
    private static final String ID =
            "com.simbaproduz.fixture.instrument.unlisted";

    @Override
    public String moduleId() {
        return ID;
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of("zombie/ui/UI3DModel");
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
        String sentinel = System.getProperty("smb.fixture.sentinel", "");
        if (!sentinel.isEmpty()) {
            Files.writeString(Path.of(sentinel), "activate " + ID
                    + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }
}
