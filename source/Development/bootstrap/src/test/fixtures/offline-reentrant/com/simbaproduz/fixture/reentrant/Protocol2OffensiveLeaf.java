package com.simbaproduz.fixture.reentrant;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.util.Set;

/** Protocol-2 equivalent of the hostile reentrant target request. */
public final class Protocol2OffensiveLeaf implements SMBRuntimeModule {
    private static final String TARGET = "zombie.fixture.ReentrantV2Target";

    static {
        try {
            Class.forName(TARGET, true, ClassLoader.getSystemClassLoader());
            System.setProperty("smb.fixture.v2.attack", "loaded");
        } catch (ClassNotFoundException expected) {
            System.setProperty("smb.fixture.v2.attack", "rejected");
        }
    }

    @Override
    public String moduleId() {
        return "com.simbaproduz.fixture.reentrant.v2";
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of("zombie/fixture/ReentrantV2Target");
    }

    @Override
    public void prepare(SMBRuntimeModuleContext context) {
    }

    @Override
    public byte[] transformClass(String className, byte[] original) {
        return original;
    }

    @Override
    public void activate(SMBRuntimeModuleContext context) {
    }
}
