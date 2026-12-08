package com.simbaproduz.fixture.protocol2;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.util.Set;

/** Neutral server-only runtime-ABI fixture for module protocol 2. */
public final class ServerRuntimeAbiModule implements SMBRuntimeModule {
    public ServerRuntimeAbiModule() {
    }

    @Override
    public String moduleId() {
        return "com.simbaproduz.fixture.protocol2.server";
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of();
    }

    @Override
    public void prepare(SMBRuntimeModuleContext context) {
        if (context.mode() != SMBRuntimeMode.SERVER) {
            throw new IllegalArgumentException("server mode is required");
        }
    }

    @Override
    public byte[] transformClass(String internalName, byte[] original) {
        return original == null ? null : original.clone();
    }

    @Override
    public void activate(SMBRuntimeModuleContext context) {
        if (context.mode() != SMBRuntimeMode.SERVER) {
            throw new IllegalArgumentException("server mode is required");
        }
    }
}
