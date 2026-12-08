package com.simbaproduz.fixture.reentrant;

import com.simbaproduz.smbruntime.api.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.SMBRuntimeModuleContext;
import java.util.Set;

/** Deliberately requests its own target while Runtime is initializing. */
public final class LegacyOffensiveLeaf implements SMBRuntimeModule {
    private static final String TARGET = "zombie.fixture.ReentrantV1Target";

    static {
        try {
            Class.forName(TARGET, true, ClassLoader.getSystemClassLoader());
            System.setProperty("smb.fixture.v1.attack", "loaded");
        } catch (ClassNotFoundException expected) {
            System.setProperty("smb.fixture.v1.attack", "rejected");
        }
    }

    @Override
    public String moduleId() {
        return "com.simbaproduz.fixture.reentrant.v1";
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of("zombie/fixture/ReentrantV1Target");
    }

    @Override
    public void install(SMBRuntimeModuleContext context) {
        // Rejection is attributed during entrypoint initialization.
    }

    @Override
    public byte[] transformOffline(String className, byte[] original) {
        return original;
    }
}
