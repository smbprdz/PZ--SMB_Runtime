package smbfixture.candidates;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

/**
 * Startup agent between the performance agent and the Runtime. With
 * {@code smb.cand.rewrite} it rewrites one game class at definition in a way
 * no candidate foresees (one extra private method); with
 * {@code smb.cand.preload} it only loads one game class, unchanged, before the
 * Runtime registers.
 */
public final class ByteRewriter {
    private ByteRewriter() {
    }

    public static void premain(String args, Instrumentation inst) throws Exception {
        String preload = System.getProperty("smb.cand.preload", "");
        if (!preload.isBlank()) {
            Class.forName(preload.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
            return;
        }
        String target = System.getProperty("smb.cand.rewrite", "");
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String name,
                    Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
                if (redefined != null || !target.equals(name)) {
                    return null;
                }
                return ClassFile.of().transformClass(ClassFile.of().parse(bytes),
                        ClassTransform.endHandler(builder -> builder.withMethod(
                                "smbUnforeseen", MethodTypeDesc.of(ConstantDescs.CD_void),
                                ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                                method -> method.withCode(CodeBuilder::return_))));
            }
        });
    }
}
