package com.simbaproduz.fixture.instrument.classtarget;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ConstantDescs;
import java.lang.reflect.AccessFlag;
import java.util.Set;

/**
 * Bridge suite leaf that transforms a real game class, bound to its bytes by
 * a v4 manifest. The transform only adds a marker field the probe can see.
 */
public final class ClassTargetLeaf implements SMBRuntimeModule {
    private static final String ID =
            "com.simbaproduz.fixture.instrument.classtarget";
    private static final String TARGET = "zombie/ui/Clock";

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
                        "SMB_FIXTURE_MARK", ConstantDescs.CD_int,
                        field -> field.withFlags(AccessFlag.PUBLIC,
                                AccessFlag.STATIC, AccessFlag.FINAL))));
    }

    /**
     * Loaded for the first time inside activate, like the classes a real leaf
     * (SMB Tattoo) touches there. It is not a target and must not count as a
     * target load during activation.
     */
    private static final class FirstLoadInActivate {
        private final String value = "loaded";
    }

    @Override
    public void activate(SMBRuntimeModuleContext context) throws Exception {
        String loaded = new FirstLoadInActivate().value;
        String sentinel = System.getProperty("smb.fixture.sentinel", "");
        if (!sentinel.isEmpty()) {
            Files.writeString(Path.of(sentinel), "activate " + ID + " route="
                    + context.route() + " helper=" + loaded + System.lineSeparator(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        }
    }
}
