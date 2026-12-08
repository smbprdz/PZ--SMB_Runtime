package smbfixture.candidates;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.MethodModel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * {@code pick <out> <class,...> <source>...}: one method per class present
 * once, with the same name and descriptor, in every source that has the
 * class (a JAR or a class directory). {@code mutate <in> <out> <name> <desc>}:
 * copies a class file with that method renamed, as a performance mod that
 * dropped the point would hand it over.
 */
public final class CandidatesTool {
    private CandidatesTool() {
    }

    public static void main(String[] args) throws Exception {
        if ("pick".equals(args[0])) {
            pick(args);
        } else if ("mutate".equals(args[0])) {
            mutate(Path.of(args[1]), Path.of(args[2]), args[3], args[4]);
        } else {
            throw new IllegalArgumentException(args[0]);
        }
    }

    private static void pick(String[] args) throws Exception {
        List<String> result = new ArrayList<>();
        for (String target : args[2].split(",")) {
            Map<String, Integer> counts = null;
            for (int index = 3; index < args.length; index++) {
                byte[] bytes = read(Path.of(args[index]), target);
                if (bytes == null) {
                    continue;
                }
                Map<String, Integer> here = new TreeMap<>();
                for (MethodModel method : ClassFile.of().parse(bytes).methods()) {
                    if (method.code().isPresent()
                            && !method.methodName().stringValue().startsWith("<")
                            && (method.flags().flagsMask()
                                    & (ClassFile.ACC_SYNTHETIC | ClassFile.ACC_BRIDGE)) == 0) {
                        here.merge(method.methodName().stringValue() + "#"
                                + method.methodType().stringValue(), 1, Integer::sum);
                    }
                }
                if (counts == null) {
                    counts = here;
                } else {
                    Map<String, Integer> previous = counts;
                    counts = new TreeMap<>();
                    for (Map.Entry<String, Integer> entry : previous.entrySet()) {
                        if (here.containsKey(entry.getKey())) {
                            counts.put(entry.getKey(), Math.max(entry.getValue(),
                                    here.get(entry.getKey())));
                        }
                    }
                }
            }
            String chosen = null;
            if (counts != null) {
                for (Map.Entry<String, Integer> entry : counts.entrySet()) {
                    if (entry.getValue() == 1) {
                        chosen = entry.getKey();
                        break;
                    }
                }
            }
            if (chosen == null) {
                throw new IllegalStateException("no common point in " + target);
            }
            result.add(target + "=" + chosen);
        }
        Files.write(Path.of(args[1]), result, StandardCharsets.UTF_8);
    }

    private static void mutate(Path source, Path out, String name, String descriptor)
            throws Exception {
        byte[] bytes = Files.readAllBytes(source);
        byte[] changed = ClassFile.of().transformClass(ClassFile.of().parse(bytes),
                ClassTransform.dropping(element -> element instanceof MethodModel method
                        && method.methodName().equalsString(name)
                        && method.methodType().equalsString(descriptor))
                        .andThen(ClassTransform.endHandler(builder -> {
                            for (MethodModel method : ClassFile.of().parse(bytes).methods()) {
                                if (method.methodName().equalsString(name)
                                        && method.methodType().equalsString(descriptor)) {
                                    builder.withMethod(name + "PointGone",
                                            method.methodTypeSymbol(),
                                            method.flags().flagsMask(),
                                            target -> {
                                                for (var element : method) {
                                                    target.with(element);
                                                }
                                            });
                                }
                            }
                        })));
        Files.createDirectories(out.getParent());
        Files.write(out, changed);
    }

    private static byte[] read(Path source, String target) throws Exception {
        if (Files.isDirectory(source)) {
            Path file = source.resolve(target + ".class");
            return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        }
        try (ZipFile jar = new ZipFile(source.toFile())) {
            ZipEntry entry = jar.getEntry(target + ".class");
            if (entry == null) {
                return null;
            }
            try (InputStream input = jar.getInputStream(entry)) {
                return input.readAllBytes();
            }
        }
    }
}
