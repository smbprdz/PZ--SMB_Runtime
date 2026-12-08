package com.simbaproduz.fixture.instrument.crossloader;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Set;

/**
 * Legacy leaf of the bridge suite (revisao 3, A1) with no targets of its own:
 * its activate makes the JVM define a class that a chain member owns, the
 * way a legacy leaf that touches a shared game class could. The sentinel
 * records whether the class came out with the member's field.
 */
public final class CrossLoaderLeaf implements SMBRuntimeModule {
    private static final String ID =
            "com.simbaproduz.fixture.instrument.crossloader";
    private static final String MEMBER_TARGET = "zombie.ui.ScreenFader";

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
        Class<?> type = Class.forName(MEMBER_TARGET, false,
                ClassLoader.getSystemClassLoader());
        boolean marked = Arrays.stream(type.getDeclaredFields())
                .anyMatch(field -> field.getName().equals("SMB_FIXTURE_CHAIN"));
        String sentinel = System.getProperty("smb.fixture.sentinel", "");
        if (!sentinel.isEmpty()) {
            Files.writeString(Path.of(sentinel), "activate " + ID
                    + " chainField=" + (marked ? "present" : "absent")
                    + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }
}
