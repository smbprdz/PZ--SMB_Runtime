import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Build-only: records every game symbol the Runtime core links against.
 *
 * <p>Reads the constant pool of each compiled core class and writes one line
 * per symbol owned by the game ({@code zombie/} or {@code se/krka/}):
 * {@code C owner}, {@code M owner name descriptor} or
 * {@code F owner name descriptor}. Types that appear only inside descriptors
 * or annotations are recorded as {@code C} lines. The output is sorted, so the
 * same classes always produce the same bytes.
 */
public final class SMBRuntimeGameSymbolExtractor {
    private static final Pattern GAME_TYPE =
            Pattern.compile("L((?:zombie|se/krka)/[A-Za-z0-9_$/]+);");

    private SMBRuntimeGameSymbolExtractor() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2) {
            throw new IllegalArgumentException(
                    "Expected compiled classes directory and output file.");
        }
        Path classes = Path.of(arguments[0]).toAbsolutePath().normalize();
        Path output = Path.of(arguments[1]).toAbsolutePath().normalize();
        TreeSet<String> symbols = new TreeSet<>();
        List<Path> files;
        try (Stream<Path> walk = Files.walk(classes)) {
            files = walk.filter(path -> path.toString().endsWith(".class"))
                    .sorted().toList();
        }
        if (files.isEmpty()) {
            throw new IllegalStateException("No compiled classes found.");
        }
        for (Path file : files) {
            try (InputStream stream = Files.newInputStream(file)) {
                collect(new DataInputStream(stream), symbols);
            }
        }
        if (symbols.isEmpty()) {
            throw new IllegalStateException("Core references no game symbol.");
        }
        Files.createDirectories(output.getParent());
        Files.writeString(output, String.join("\n", symbols) + "\n",
                StandardCharsets.UTF_8);
        System.out.println("SMB_RUNTIME_GAME_SYMBOLS_PASS count="
                + symbols.size() + " classes=" + files.size());
    }

    private static void collect(DataInputStream in, TreeSet<String> symbols)
            throws IOException {
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("Not a class file.");
        }
        in.readUnsignedShort();
        in.readUnsignedShort();
        int count = in.readUnsignedShort();
        int[] tags = new int[count];
        String[] utf8 = new String[count];
        int[] first = new int[count];
        int[] second = new int[count];
        for (int index = 1; index < count; index++) {
            int tag = in.readUnsignedByte();
            tags[index] = tag;
            switch (tag) {
                case 1 -> utf8[index] = in.readUTF();
                case 3, 4 -> in.readInt();
                case 5, 6 -> {
                    in.readLong();
                    index++;
                }
                case 7, 8, 16, 19, 20 -> first[index] = in.readUnsignedShort();
                case 9, 10, 11, 12, 17, 18 -> {
                    first[index] = in.readUnsignedShort();
                    second[index] = in.readUnsignedShort();
                }
                case 15 -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new IOException("Unknown constant tag " + tag);
            }
        }
        for (int index = 1; index < count; index++) {
            switch (tags[index]) {
                case 1 -> {
                    Matcher matcher = GAME_TYPE.matcher(utf8[index]);
                    while (matcher.find()) {
                        symbols.add("C " + matcher.group(1));
                    }
                }
                case 7 -> {
                    String name = utf8[first[index]];
                    if (isGameOwner(name)) {
                        symbols.add("C " + name);
                    }
                }
                case 9, 10, 11 -> {
                    String owner = utf8[first[first[index]]];
                    if (!isGameOwner(owner)) {
                        break;
                    }
                    int nameAndType = second[index];
                    String name = utf8[first[nameAndType]];
                    String descriptor = utf8[second[nameAndType]];
                    symbols.add((tags[index] == 9 ? "F " : "M ") + owner + " "
                            + name + " " + descriptor);
                }
                default -> {
                }
            }
        }
    }

    private static boolean isGameOwner(String name) {
        return name != null
                && (name.startsWith("zombie/") || name.startsWith("se/krka/"));
    }
}
