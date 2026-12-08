package smbfixture.candidates;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Instruction;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Last startup agent of a candidate run and its main class. The run is the
 * player's launch without the game: SMB bootstrap as system class loader,
 * the performance agent first, the SMB instrumentation bridge, then this.
 * {@code main} defines the requested game classes without initializing them,
 * retransforms each one with an observer registered last to read the bytes
 * the JVM holds, and prints which fixture hooks they carry and the Runtime
 * status as the Lua side reads it.
 */
public final class CandidatesObserver {
    private static final String HOOKS = "com/simbaproduz/fixture/candidates/PointHooks";
    private static volatile Instrumentation instrumentation;

    private CandidatesObserver() {
    }

    public static void premain(String args, Instrumentation inst) {
        instrumentation = inst;
    }

    public static void main(String[] args) throws Exception {
        ClassLoader system = ClassLoader.getSystemClassLoader();
        LinkedHashMap<String, String> loads = new LinkedHashMap<>();
        for (String name : System.getProperty("smb.cand.load", "").split(",")) {
            if (name.isBlank()) {
                continue;
            }
            try {
                Class.forName(name.replace('/', '.'), false, system);
                loads.put(name, "defined");
            } catch (Throwable throwable) {
                loads.put(name, "failed:" + throwable.getClass().getSimpleName());
            }
        }
        Set<String> observed = new LinkedHashSet<>(loads.keySet());
        ConcurrentHashMap<String, byte[]> seen = new ConcurrentHashMap<>();
        Instrumentation inst = instrumentation;
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(Module module, ClassLoader loader, String className,
                    Class<?> redefined, ProtectionDomain domain, byte[] buffer) {
                if (redefined != null && className != null && observed.contains(className)) {
                    seen.put(className, buffer.clone());
                }
                return null;
            }
        }, true);
        Map<String, String> hooks = new LinkedHashMap<>();
        for (Class<?> type : inst.getAllLoadedClasses()) {
            String name = type.getName().replace('.', '/');
            if (observed.contains(name) && type.getClassLoader() == system) {
                try {
                    inst.retransformClasses(type);
                } catch (Throwable throwable) {
                    hooks.put(name, "observe_failed:" + throwable.getClass().getSimpleName());
                }
            }
        }
        String dump = System.getProperty("smb.cand.dump", "");
        for (String name : observed) {
            byte[] bytes = seen.get(name);
            if (bytes != null && !dump.isBlank()) {
                java.nio.file.Path file = java.nio.file.Path.of(dump, name + ".class");
                java.nio.file.Files.createDirectories(file.getParent());
                java.nio.file.Files.write(file, bytes);
            }
            if (bytes != null) {
                List<String> leaves = hookLeaves(bytes);
                hooks.put(name, (leaves.isEmpty() ? "none" : String.join("+", leaves))
                        + " sha256=" + sha256(bytes).substring(0, 16));
            } else {
                hooks.putIfAbsent(name, "not_observed");
            }
        }
        for (Map.Entry<String, String> entry : loads.entrySet()) {
            System.out.println("CAND_LOAD " + entry.getKey() + " " + entry.getValue());
        }
        for (Map.Entry<String, String> entry : hooks.entrySet()) {
            System.out.println("CAND_HOOKS " + entry.getKey() + " " + entry.getValue());
        }
        // smb.cand.members=owner#member,...: whether a loaded class declares a field or
        // method of that name (a patch that adds a member to one class and reads it from
        // another is consistent only when both classes carry it).
        for (String spec : System.getProperty("smb.cand.members", "").split(",")) {
            int hash = spec.indexOf('#');
            if (hash <= 0) {
                continue;
            }
            String owner = spec.substring(0, hash);
            String member = spec.substring(hash + 1);
            String present;
            try {
                Class<?> type = Class.forName(owner.replace('/', '.'), false, system);
                boolean found = false;
                for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                    found |= field.getName().equals(member);
                }
                for (Method method : type.getDeclaredMethods()) {
                    found |= method.getName().equals(member);
                }
                present = found ? "present" : "absent";
            } catch (Throwable throwable) {
                present = "failed:" + throwable.getClass().getSimpleName();
            }
            System.out.println("CAND_MEMBER " + owner + " " + member + " " + present);
        }
        Class<?> report = Class.forName("com.simbaproduz.smbruntime.SMBRuntimeReport", false, system);
        Method status = report.getDeclaredMethod("getStatusJson");
        status.setAccessible(true);
        System.out.println("CAND_STATUS " + status.invoke(null));
    }

    private static List<String> hookLeaves(byte[] bytes) {
        List<String> result = new ArrayList<>();
        ClassModel model = ClassFile.of().parse(bytes);
        for (MethodModel method : model.methods()) {
            if (method.code().isEmpty()) {
                continue;
            }
            String pending = null;
            for (CodeElement element : method.code().get()) {
                if (!(element instanceof Instruction)) {
                    continue;
                }
                if (element instanceof ConstantInstruction constant
                        && constant.constantValue() instanceof String text) {
                    pending = text;
                    continue;
                }
                if (element instanceof InvokeInstruction call
                        && HOOKS.equals(call.owner().asInternalName())
                        && "hit".equals(call.name().stringValue()) && pending != null) {
                    result.add(pending);
                }
                pending = null;
            }
        }
        return result;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
