package com.simbaproduz.fixture.reentrant;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.util.Set;

/** Healthy sibling which proves one rejected leaf does not stop Runtime. */
public final class Protocol2SafeLeaf implements SMBRuntimeModule {
    @Override
    public String moduleId() {
        return "com.simbaproduz.fixture.reentrant.safe";
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of("zombie/fixture/SafeTarget");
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
        System.setProperty("smb.fixture.safe.activation", "active");
    }
}
