package smbfixture;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ConstantDescs;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

/**
 * Builds a stand-in for a performance mod's copy of a game class: the
 * zombie/ui/Clock of the game JAR with one extra field, in its own JAR that
 * the suite puts ahead of the game JAR on the class path.
 */
public final class AltClockMaker {
    private static final String ENTRY = "zombie/ui/Clock.class";

    private AltClockMaker() {
    }

    public static void main(String[] arguments) throws Exception {
        byte[] original;
        try (JarFile jar = new JarFile(Path.of(arguments[0]).toFile(), false)) {
            JarEntry entry = jar.getJarEntry(ENTRY);
            if (entry == null) {
                throw new IllegalStateException("Clock missing in the game JAR");
            }
            original = jar.getInputStream(entry).readAllBytes();
        }
        ClassFile files = ClassFile.of();
        byte[] alternative = files.transformClass(files.parse(original),
                ClassTransform.endHandler(builder -> builder.withField(
                        "SMB_FIXTURE_ALT_SOURCE", ConstantDescs.CD_int,
                        field -> field.withFlags(AccessFlag.PUBLIC,
                                AccessFlag.STATIC, AccessFlag.FINAL))));
        Path output = Path.of(arguments[1]);
        Files.createDirectories(output.getParent());
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(output))) {
            JarEntry entry = new JarEntry(ENTRY);
            entry.setTime(946684800000L);
            jar.putNextEntry(entry);
            jar.write(alternative);
            jar.closeEntry();
        }
        System.out.println("SMB_ALT_CLOCK sha256=" + HexFormat.of().withUpperCase()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(alternative)));
    }
}
