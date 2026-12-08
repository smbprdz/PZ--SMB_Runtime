package com.simbaproduz.fixture.instrument.eagertarget;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ConstantDescs;
import java.lang.reflect.AccessFlag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;

/**
 * Control leaf of the bridge suite: it loads its own declared target inside
 * activate. The host must refuse this leaf (target_loaded_during_activation)
 * and only this leaf, so loading a non-target class stays allowed while a
 * real target load before publication stays forbidden.
 */
public final class EagerTargetLeaf implements SMBRuntimeModule {
    private static final String ID =
            "com.simbaproduz.fixture.instrument.eagertarget";
    private static final String TARGET = "zombie/ui/ObjectTooltip";

    @Override
    public String moduleId() {
        return ID;
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of(TARGET);
    }

    @Override
    public void prepare(SMBRuntimeModuleContext context) {
    }

    @Override
    public byte[] transformClass(String internalName, byte[] original) {
        if (!TARGET.equals(internalName)) {
            return null;
        }
        ClassFile files = ClassFile.of();
        return files.transformClass(files.parse(original),
                ClassTransform.endHandler(builder -> builder.withField(
                        "SMB_FIXTURE_EAGER", ConstantDescs.CD_int,
                        field -> field.withFlags(AccessFlag.PUBLIC,
                                AccessFlag.STATIC, AccessFlag.FINAL))));
    }

    @Override
    public void activate(SMBRuntimeModuleContext context) throws Exception {
        Class.forName(TARGET.replace('/', '.'), false,
                ClassLoader.getSystemClassLoader());
        String sentinel = System.getProperty("smb.fixture.sentinel", "");
        if (!sentinel.isEmpty()) {
            Files.writeString(Path.of(sentinel), "activate " + ID
                    + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
    }
}
