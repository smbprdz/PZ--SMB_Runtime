import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Build-only namespace relocation. This class is never shipped to players. */
public final class SMBRuntimeRelocator {
    private static final String SOURCE_PREFIX = "org/objectweb/asm";
    private static final String DEFAULT_TARGET_PREFIX =
            "com/simbaproduz/smbruntime/internal/asm";

    private SMBRuntimeRelocator() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2 && arguments.length != 3) {
            throw new IllegalArgumentException(
                    "Expected <input-dir> <output-dir> [target-prefix].");
        }
        Path input = Path.of(arguments[0]).toAbsolutePath().normalize();
        Path output = Path.of(arguments[1]).toAbsolutePath().normalize();
        String targetPrefix = arguments.length == 3
                ? arguments[2] : DEFAULT_TARGET_PREFIX;
        if (!targetPrefix.matches(
                "[a-z][a-z0-9]*(?:/[a-z][a-z0-9]*){2,15}/internal/asm")) {
            throw new IllegalArgumentException(
                    "Unsafe ASM relocation target.");
        }
        if (!Files.isDirectory(input) || input.equals(output)
                || output.startsWith(input) || input.startsWith(output)) {
            throw new IllegalArgumentException("Unsafe relocation roots.");
        }
        Files.createDirectories(output);
        Remapper remapper = new Remapper() {
            @Override
            public String map(String internalName) {
                if (internalName != null && (internalName.equals(SOURCE_PREFIX)
                        || internalName.startsWith(SOURCE_PREFIX + "/"))) {
                    return targetPrefix
                            + internalName.substring(SOURCE_PREFIX.length());
                }
                return internalName;
            }

            @Override
            public Object mapValue(Object value) {
                if (value instanceof String text && text.contains(SOURCE_PREFIX)) {
                    return text.replace(SOURCE_PREFIX, targetPrefix);
                }
                return super.mapValue(value);
            }
        };

        int classes = 0;
        try (var paths = Files.walk(input)) {
            for (Path source : paths.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(Path::toString)).toList()) {
                Path relative = input.relativize(source);
                if (!source.getFileName().toString().endsWith(".class")) {
                    Path target = output.resolve(relative);
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                    continue;
                }
                byte[] original = Files.readAllBytes(source);
                ClassReader reader = new ClassReader(original);
                ClassWriter writer = new ClassWriter(0);
                reader.accept(new ClassRemapper(writer, remapper), 0);
                byte[] relocated = writer.toByteArray();
                if (new String(relocated, StandardCharsets.ISO_8859_1)
                        .contains(SOURCE_PREFIX)) {
                    throw new IllegalStateException("Unrelocated ASM reference in " + relative);
                }
                String relocatedName = new ClassReader(relocated).getClassName();
                Path target = output.resolve(relocatedName + ".class");
                Files.createDirectories(target.getParent());
                Files.write(target, relocated);
                classes++;
            }
        }
        System.out.println("SMB_RUNTIME_RELOCATION_PASS classes=" + classes);
    }
}
