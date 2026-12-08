package com.simbaproduz.smbruntime;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public final class SMBRuntimeTransformer implements ClassFileTransformer {
    private final boolean server;
    private final boolean lateHook;
    private final boolean coopOnly;

    public SMBRuntimeTransformer() {
        this(false, false, false);
    }

    private SMBRuntimeTransformer(boolean server, boolean lateHook,
            boolean coopOnly) {
        this.server = server;
        this.lateHook = lateHook;
        this.coopOnly = coopOnly;
    }

    static SMBRuntimeTransformer serverBridgeOnly() {
        return new SMBRuntimeTransformer(true, false, false);
    }

    /** Late hook for the Host server launcher only (client mode). */
    static SMBRuntimeTransformer lateCoopHook() {
        return new SMBRuntimeTransformer(false, true, true);
    }

    /**
     * Retransformation hook for a host target that another startup agent
     * loaded before Runtime registered. The caller has already proven the
     * original class bytes in the admitted game JAR; the buffer seen here may
     * carry that other agent's transformation, so it is checked by structure
     * (one exposeAll, one return, no earlier hook), not by its hash. It stays
     * registered so a later retransformation by the other agent keeps the hook.
     */
    static SMBRuntimeTransformer lateHook(boolean server) {
        return new SMBRuntimeTransformer(server, true, false);
    }

    /**
     * Targets the offline route defines itself and modules may not own. The
     * Host server launcher is deliberately absent: it is transformed only on
     * the instrumentation route, inside its original definition.
     */
    static Set<String> targetClasses(boolean serverMode) {
        return Set.of(SMBRuntimeConstants.EXPOSER_CLASS);
    }

    @Override
    public byte[] transform(Module module, ClassLoader loader,
            String className, Class<?> classBeingRedefined,
            ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        boolean target = coopOnly
                ? SMBRuntimeConstants.COOP_MASTER_CLASS.equals(className)
                : SMBRuntimeConstants.EXPOSER_CLASS.equals(className)
                    || (!server && !lateHook
                        && SMBRuntimeConstants.COOP_MASTER_CLASS.equals(className));
        if (target && !isGameDefiningLoader(loader)) {
            return reject(className, "foreign_game_loader:" + loaderKind(loader));
        }
        return transformTarget(className, classBeingRedefined, classfileBuffer);
    }

    // Stock instrumentation routes define the certified game JAR in the
    // system loader. An isolated loader may hide SMB hooks or define its own
    // Kahlua types, even when defining identical certified game bytes.
    static boolean isGameDefiningLoader(ClassLoader loader) {
        return loader != null && loader == ClassLoader.getSystemClassLoader();
    }

    static String loaderKind(ClassLoader loader) {
        return loader == null ? "bootstrap" : loader.getClass().getName();
    }

    private byte[] transformTarget(String className, Class<?> classBeingRedefined,
            byte[] classfileBuffer) {
        if (!server && SMBRuntimeConstants.COOP_MASTER_CLASS.equals(className)) {
            if (lateHook && !coopOnly) {
                return null;
            }
            return transformCoopTarget(className, classBeingRedefined,
                    classfileBuffer);
        }
        if (coopOnly || !SMBRuntimeConstants.EXPOSER_CLASS.equals(className)) {
            return null;
        }
        if (classfileBuffer == null || classfileBuffer.length < 8) {
            return reject(className, "invalid_class_bytes");
        }
        SMBRuntimeReport.increment("hostTransformScans");
        try {
            if (classBeingRedefined != null && !lateHook) {
                return reject(className,
                        "redefinition_or_duplicate_transform");
            }
            int major = ((classfileBuffer[6] & 0xff) << 8)
                    | (classfileBuffer[7] & 0xff);
            if (major != SMBRuntimeConstants.EXPECTED_CLASS_MAJOR) {
                return reject(className,
                        "unexpected_class_major_" + major);
            }
            String classHash = SMBRuntimeHash.sha256(classfileBuffer);
            if (!lateHook && !SMBRuntimeGameProfiles.acceptsExposer(classHash)) {
                return reject(className, "exposer_class_hash_mismatch");
            }
            return transformExposer(classfileBuffer,
                    server ? "installServer" : "installClient");
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            return reject(className,
                    "transform_exception_"
                            + throwable.getClass().getSimpleName());
        }
    }

    byte[] transformOffline(String className, byte[] classfileBuffer) {
        return transformTarget(className, null, classfileBuffer);
    }

    /**
     * Host server launcher. A first definition must carry the bytes pinned for
     * the certified build, or bytes the Runtime read at startup as a copy of
     * that class another mod hands the JVM (then the hook keeps that mod's own
     * agent in the server command, see {@link SMBRuntimeCoop}); a late
     * retransformation (another agent loaded the class first) was already
     * proven against the game JAR by the caller and is checked here by
     * structure. Either way exactly one call site is added and verified, or
     * the class stays untouched.
     */
    private byte[] transformCoopTarget(String className,
            Class<?> classBeingRedefined, byte[] classfileBuffer) {
        if (classfileBuffer == null || classfileBuffer.length < 8) {
            return reject(className, "invalid_class_bytes");
        }
        SMBRuntimeReport.increment("coopTransformScans");
        try {
            if (classBeingRedefined != null && !lateHook) {
                return reject(className,
                        "redefinition_or_duplicate_transform");
            }
            int major = ((classfileBuffer[6] & 0xff) << 8)
                    | (classfileBuffer[7] & 0xff);
            if (major != SMBRuntimeConstants.EXPECTED_CLASS_MAJOR) {
                return reject(className, "unexpected_class_major_" + major);
            }
            if (lateHook) {
                return transformCoopMaster(classfileBuffer);
            }
            String hash = SMBRuntimeHash.sha256(classfileBuffer);
            if (SMBRuntimeGameProfiles.acceptsCoopMaster(hash)) {
                return transformCoopMaster(classfileBuffer);
            }
            if (!SMBRuntimeGameProfiles.acceptsCoopCandidate(hash)) {
                return reject(className, "coop_master_class_hash_mismatch");
            }
            SMBRuntimeReport.event("coop_candidate_accepted",
                    "classSha256", hash);
            return transformCoopMaster(classfileBuffer,
                    SMBRuntimeConstants.COOP_COMPANION_HOOK_METHOD);
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            return reject(className, "transform_exception_"
                    + throwable.getClass().getSimpleName());
        }
    }

    static byte[] transformCoopMaster(byte[] original) {
        return transformCoopMaster(original, SMBRuntimeConstants.COOP_HOOK_METHOD);
    }

    private static byte[] transformCoopMaster(byte[] original, String hookMethod) {
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, ClassReader.EXPAND_FRAMES);
        if (!SMBRuntimeConstants.COOP_MASTER_CLASS.equals(node.name)
                || countCoopHooks(node) != 0) {
            return reject(node.name,
                    "coop_master_identity_or_existing_hook_mismatch");
        }
        List<MethodNode> methods = matchingMethods(node,
                SMBRuntimeConstants.COOP_LAUNCH_METHOD,
                SMBRuntimeConstants.COOP_LAUNCH_DESCRIPTOR);
        if (methods.size() != 1) {
            return reject(node.name, "coop_launch_method_cardinality_mismatch");
        }
        List<MethodInsnNode> sites = processBuilderListConstructors(
                methods.getFirst());
        if (sites.size() != 1) {
            return reject(node.name, "coop_process_builder_cardinality_mismatch");
        }
        InsnList hook = new InsnList();
        hook.add(new InsnNode(Opcodes.DUP));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                SMBRuntimeConstants.COOP_HOOK_CLASS,
                hookMethod, SMBRuntimeConstants.COOP_HOOK_DESCRIPTOR, false));
        methods.getFirst().instructions.insertBefore(sites.getFirst(), hook);

        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] transformed = writer.toByteArray();
        if (!verifyCoopMaster(transformed, hookMethod)) {
            return reject(node.name, "coop_post_transform_verification_failed");
        }
        SMBRuntimeReport.event("coop_transform_applied",
                "outputSha256", SMBRuntimeHash.sha256(transformed));
        return transformed;
    }

    private static boolean verifyCoopMaster(byte[] bytes, String hookMethod) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG);
        if (countCoopHooks(node) != 1) {
            return false;
        }
        List<MethodNode> methods = matchingMethods(node,
                SMBRuntimeConstants.COOP_LAUNCH_METHOD,
                SMBRuntimeConstants.COOP_LAUNCH_DESCRIPTOR);
        if (methods.size() != 1) {
            return false;
        }
        List<MethodInsnNode> sites = processBuilderListConstructors(
                methods.getFirst());
        if (sites.size() != 1) {
            return false;
        }
        AbstractInsnNode call = sites.getFirst().getPrevious();
        AbstractInsnNode dup = call == null ? null : call.getPrevious();
        return call instanceof MethodInsnNode hook
                && SMBRuntimeConstants.COOP_HOOK_CLASS.equals(hook.owner)
                && hookMethod.equals(hook.name)
                && SMBRuntimeConstants.COOP_HOOK_DESCRIPTOR.equals(hook.desc)
                && hook.getOpcode() == Opcodes.INVOKESTATIC
                && dup != null && dup.getOpcode() == Opcodes.DUP;
    }

    private static int countCoopHooks(ClassNode node) {
        int count = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && SMBRuntimeConstants.COOP_HOOK_CLASS.equals(
                                call.owner)) {
                    count++;
                }
            }
        }
        return count;
    }

    private static List<MethodInsnNode> processBuilderListConstructors(
            MethodNode method) {
        List<MethodInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction instanceof MethodInsnNode call
                    && call.getOpcode() == Opcodes.INVOKESPECIAL
                    && "java/lang/ProcessBuilder".equals(call.owner)
                    && "<init>".equals(call.name)
                    && "(Ljava/util/List;)V".equals(call.desc)) {
                result.add(call);
            }
        }
        return result;
    }

    private static byte[] transformExposer(byte[] original,
            String installMethod) {
        ClassReader reader = new ClassReader(original);
        ClassNode node = new ClassNode(Opcodes.ASM9);
        reader.accept(node, ClassReader.EXPAND_FRAMES);
        if (!SMBRuntimeConstants.EXPOSER_CLASS.equals(node.name)
                || containsHostHook(node)) {
            return reject(node.name,
                    "exposer_identity_or_existing_hook_mismatch");
        }
        List<MethodNode> methods = matchingMethods(node, "exposeAll", "()V");
        if (methods.size() != 1) {
            return reject(node.name,
                    "exposer_method_cardinality_mismatch");
        }
        MethodNode exposeAll = methods.getFirst();
        List<AbstractInsnNode> returns = instructionsWithOpcode(
                exposeAll, Opcodes.RETURN);
        if (returns.size() != 1) {
            return reject(node.name,
                    "exposer_return_cardinality_mismatch");
        }
        InsnList bridge = new InsnList();
        bridge.add(new VarInsnNode(Opcodes.ALOAD, 0));
        bridge.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
                SMBRuntimeConstants.LUA_BRIDGE_CLASS, installMethod,
                "(Ljava/lang/Object;)V", false));
        exposeAll.instructions.insertBefore(returns.getFirst(), bridge);

        ClassWriter writer = new ClassWriter(reader,
                ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] transformed = writer.toByteArray();
        if (!verifyExposer(transformed, installMethod)) {
            return reject(node.name,
                    "exposer_post_transform_verification_failed");
        }
        SMBRuntimeReport.hostBridgeTransformed(
                SMBRuntimeHash.sha256(transformed));
        return transformed;
    }

    private static boolean verifyExposer(byte[] bytes,
            String installMethod) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG);
        List<MethodNode> methods = matchingMethods(node, "exposeAll", "()V");
        if (methods.size() != 1) {
            return false;
        }
        int count = 0;
        for (AbstractInsnNode instruction
                : methods.getFirst().instructions) {
            if (instruction instanceof MethodInsnNode call
                    && SMBRuntimeConstants.LUA_BRIDGE_CLASS.equals(
                            call.owner)
                    && installMethod.equals(call.name)
                    && "(Ljava/lang/Object;)V".equals(call.desc)
                    && call.getOpcode() == Opcodes.INVOKESTATIC) {
                count++;
            }
        }
        return count == 1;
    }

    private static boolean containsHostHook(ClassNode node) {
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && SMBRuntimeConstants.LUA_BRIDGE_CLASS.equals(
                                call.owner)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<MethodNode> matchingMethods(ClassNode node,
            String name, String descriptor) {
        List<MethodNode> result = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if (name.equals(method.name)
                    && descriptor.equals(method.desc)) {
                result.add(method);
            }
        }
        return result;
    }

    private static List<AbstractInsnNode> instructionsWithOpcode(
            MethodNode method, int opcode) {
        List<AbstractInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() == opcode) {
                result.add(instruction);
            }
        }
        return result;
    }

    private static byte[] reject(String className, String reason) {
        SMBRuntimeReport.increment("hostTransformsRejected");
        SMBRuntimeReport.error("host_transform_rejected",
                (className == null ? "unknown" : className)
                        + ":" + reason);
        return null;
    }

    private static void rethrowFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
        if (throwable instanceof Error error
                && "java.lang.ThreadDeath".equals(
                        error.getClass().getName())) {
            throw error;
        }
    }
}
