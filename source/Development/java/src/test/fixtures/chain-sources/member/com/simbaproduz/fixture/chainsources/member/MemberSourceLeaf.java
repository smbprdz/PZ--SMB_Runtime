package com.simbaproduz.fixture.chainsources.member;

import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModule;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeModuleContext;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** Chain member of the fixture target, packaged alone with its own v4 sidecar. */
public final class MemberSourceLeaf implements SMBRuntimeModule {
    /** SHA-256 of every input this leaf was asked to transform. */
    public static final List<String> SEEN = new CopyOnWriteArrayList<>();
    public static final String ID = "com.simbaproduz.fixture.chain-source-member";

    @Override
    public String moduleId() {
        return ID;
    }

    @Override
    public Set<String> targetClasses() {
        return Set.of("zombie/fixture/Target");
    }

    @Override
    public void prepare(SMBRuntimeModuleContext context) {
    }

    @Override
    public byte[] transformClass(String internalName, byte[] original)
            throws Exception {
        SEEN.add(HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(original)));
        return ClassFile.of().transformClass(ClassFile.of().parse(original),
                ClassTransform.endHandler(builder -> builder.withMethod(
                        "sourceMember", MethodTypeDesc.of(ConstantDescs.CD_void),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                        method -> method.withCode(CodeBuilder::return_))));
    }

    @Override
    public void activate(SMBRuntimeModuleContext context) {
    }

    @Override
    public int chainOrder() {
        return 10;
    }

    @Override
    public boolean acceptsTransformedInput() {
        return true;
    }
}
