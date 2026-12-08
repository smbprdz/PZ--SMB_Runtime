package com.simbaproduz.fixture.instrument.chainmember;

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
 * Chain member of the bridge suite (revisao 3, A1): it signs
 * modules.chain.v1, owns one game class and marks it with a field. Alone it
 * must end active with its field in the class; next to a legacy leaf that
 * loads its target during activation, the suite records what the host does.
 */
public final class ChainMemberLeaf implements SMBRuntimeModule {
    private static final String ID =
            "com.simbaproduz.fixture.instrument.chainmember";
    private static final String TARGET = "zombie/ui/ScreenFader";

    @Override
    public String moduleId() {
        return ID;
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of(TARGET);
    }

    @Override
    public int chainOrder() {
        return 100;
    }

    @Override
    public boolean acceptsTransformedInput() {
        return true;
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
                        "SMB_FIXTURE_CHAIN", ConstantDescs.CD_int,
                        field -> field.withFlags(AccessFlag.PUBLIC,
                                AccessFlag.STATIC, AccessFlag.FINAL))));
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
