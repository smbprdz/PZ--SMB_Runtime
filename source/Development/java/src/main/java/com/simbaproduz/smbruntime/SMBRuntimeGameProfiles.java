package com.simbaproduz.smbruntime;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Selects the game profile the Runtime runs against.
 *
 * <p>A certified profile is an audited game JAR listed in
 * {@link SMBRuntimeConstants#CERTIFIED_PROFILES}. A structural profile is a
 * JAR outside that list which the signed core manifest allowed. It is reachable
 * only through a bootstrap that verified that manifest, and it requires every
 * game symbol the core links against to resolve in the actual JAR. Without a
 * bootstrap handoff only certified profiles are admitted.
 */
final class SMBRuntimeGameProfiles {
    static final String CERTIFIED = "certified";
    static final String STRUCTURAL = "structural";
    static final String UNCERTIFIED_BUILD = "uncertified";
    private static final String SYMBOLS_RESOURCE =
            "/META-INF/smb-runtime/game-symbols.txt";
    private static final Pattern HASH = Pattern.compile("[0-9A-F]{64}");
    private static final Pattern BUILD =
            Pattern.compile("[0-9]{1,4}\\.[0-9]{1,4}(\\.[0-9]{1,4})?");
    private static final Pattern INTERNAL_NAME =
            Pattern.compile("(zombie|se/krka)/[A-Za-z0-9_$/]{1,512}");
    private static final int MAX_SYMBOLS = 4096;
    private static final int MAX_CLASS_BYTES = 4 * 1024 * 1024;
    private static final int MAX_HIERARCHY_DEPTH = 64;
    private static final Object LOCK = new Object();
    private static Handoff handoff;
    private static volatile Selection selected;
    private static volatile String lastDetail = "";

    private SMBRuntimeGameProfiles() {
    }

    record Selection(String status, String gameBuild, String gameJarSha256,
            String exposerClassSha256) {
    }

    private record Handoff(String status, String gameBuild,
            String gameJarSha256) {
    }

    /**
     * Accepts the profile a bootstrap selected from a verified core manifest.
     * It may be called once and only before admission.
     */
    static void configure(String status, String gameBuild,
            String gameJarSha256) {
        String hash = normalizeHash(gameJarSha256);
        if (!HASH.matcher(hash).matches()) {
            throw new IllegalArgumentException("game_profile_hash_invalid");
        }
        if (CERTIFIED.equals(status)) {
            if (gameBuild == null || !BUILD.matcher(gameBuild).matches()) {
                throw new IllegalArgumentException(
                        "game_profile_build_invalid");
            }
        } else if (STRUCTURAL.equals(status)) {
            if (!UNCERTIFIED_BUILD.equals(gameBuild)) {
                throw new IllegalArgumentException(
                        "game_profile_build_invalid");
            }
        } else {
            throw new IllegalArgumentException("game_profile_status_invalid");
        }
        synchronized (LOCK) {
            if (handoff != null || selected != null) {
                throw new IllegalStateException(
                        "game_profile_already_configured");
            }
            handoff = new Handoff(status, gameBuild, hash);
        }
    }

    /**
     * Admits the game JAR whose SHA-256 is {@code actualHash}.
     *
     * @return {@code null} when admitted, otherwise the no-go code; the
     *     detail is available from {@link #lastDetail()}
     */
    static String admit(Path gameJar, String actualHash) {
        String hash = normalizeHash(actualHash);
        Handoff offered;
        synchronized (LOCK) {
            Selection current = selected;
            if (current != null) {
                return current.gameJarSha256().equals(hash)
                        ? null : reject("game_profile_already_selected", hash);
            }
            offered = handoff;
        }
        SMBRuntimeConstants.CertifiedProfile certified = certified(hash);
        Selection candidate;
        if (offered == null) {
            if (certified == null) {
                return reject("game_jar_hash_mismatch", hash);
            }
            candidate = selection(certified);
        } else if (!offered.gameJarSha256().equals(hash)) {
            return reject("game_profile_handoff_mismatch", hash);
        } else if (CERTIFIED.equals(offered.status())) {
            if (certified == null
                    || !certified.gameBuild().equals(offered.gameBuild())) {
                return reject("game_profile_not_certified", hash);
            }
            candidate = selection(certified);
        } else {
            candidate = new Selection(STRUCTURAL, UNCERTIFIED_BUILD, hash,
                    "");
        }
        String symbols = verifyGameSymbols(gameJar, candidate.status());
        if (symbols != null) {
            return symbols;
        }
        synchronized (LOCK) {
            if (selected == null) {
                selected = candidate;
            } else if (!selected.equals(candidate)) {
                return reject("game_profile_already_selected", hash);
            }
        }
        SMBRuntimeReport.gameProfile(candidate.status(),
                candidate.gameBuild(), candidate.gameJarSha256());
        return null;
    }

    static String lastDetail() {
        return lastDetail;
    }

    /**
     * Whether the game JAR carries a JAR signature. In a signed package the
     * JVM refuses a class defined without the package signers, so such a
     * game can only be transformed inside its original definition, through
     * instrumentation.
     */
    static boolean isSignedJar(Path gameJar) throws IOException {
        try (JarFile jar = new JarFile(gameJar.toFile(), false)) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName()
                        .toUpperCase(Locale.ROOT);
                if (name.startsWith("META-INF/") && name.endsWith(".SF")
                        && name.indexOf('/', "META-INF/".length()) < 0) {
                    return true;
                }
            }
        }
        return false;
    }

    static Selection selected() {
        return selected;
    }

    static String selectedStatus() {
        Selection current = selected;
        return current == null ? "" : current.status();
    }

    static String selectedBuild() {
        Selection current = selected;
        return current == null ? "" : current.gameBuild();
    }

    /**
     * Whether the Host server launcher may be transformed. Only a certified
     * profile qualifies, and only with the exact bytes pinned for its build; a
     * structural profile never carries Runtime into the hosted server. Offline
     * tooling without an admitted profile accepts only pinned bytes.
     */
    static boolean acceptsCoopMaster(String classHash) {
        String hash = normalizeHash(classHash);
        Selection current = selected;
        if (current == null) {
            return SMBRuntimeConstants.COOP_MASTER_CLASS_SHA256
                    .containsValue(hash);
        }
        if (!CERTIFIED.equals(current.status())) {
            return false;
        }
        String pinned = SMBRuntimeConstants.COOP_MASTER_CLASS_SHA256
                .get(current.gameBuild());
        return pinned != null && pinned.equals(hash);
    }

    /**
     * Whether Host server launcher bytes that are not the game JAR entry may
     * be transformed: only on a certified profile, and only bytes the Runtime
     * read at startup as a candidate of that class (a copy another mod hands
     * the JVM). The transform itself still requires exactly one call site
     * and verifies it afterwards.
     */
    static boolean acceptsCoopCandidate(String classHash) {
        Selection current = selected;
        return current != null && CERTIFIED.equals(current.status())
                && SMBRuntimeConstants.COOP_MASTER_CLASS_SHA256.containsKey(
                        current.gameBuild())
                && SMBRuntimeTargetSources.isCoopCandidate(classHash);
    }

    /**
     * Whether the host target bytes may be transformed. A certified profile
     * accepts only its own audited bytes; a structural profile relies on the
     * transformer's structural verification. Offline tooling that never
     * admitted a profile accepts only audited bytes.
     */
    static boolean acceptsExposer(String classHash) {
        String hash = normalizeHash(classHash);
        Selection current = selected;
        if (current == null) {
            for (SMBRuntimeConstants.CertifiedProfile profile
                    : SMBRuntimeConstants.CERTIFIED_PROFILES) {
                if (profile.exposerClassSha256().equals(hash)) {
                    return true;
                }
            }
            return false;
        }
        if (CERTIFIED.equals(current.status())) {
            return current.exposerClassSha256().equals(hash);
        }
        return STRUCTURAL.equals(current.status());
    }

    /**
     * Resolves every game symbol recorded in the core at build time against
     * the JAR the game is running. Structural profiles require the record;
     * certified profiles were proven at build time and use it as a guard.
     */
    static String verifyGameSymbols(Path gameJar, String status) {
        List<String[]> symbols;
        try (InputStream stream = SMBRuntimeGameProfiles.class
                .getResourceAsStream(SYMBOLS_RESOURCE)) {
            if (stream == null) {
                return STRUCTURAL.equals(status)
                        ? reject("game_symbols_unavailable", SYMBOLS_RESOURCE)
                        : null;
            }
            symbols = parseSymbols(stream);
        } catch (IOException | IllegalArgumentException exception) {
            return reject("game_symbols_invalid", exception.getMessage());
        }
        try (JarFile jar = new JarFile(gameJar.toFile(), false,
                ZipFile.OPEN_READ, Runtime.version())) {
            Map<String, ClassNode> cache = new HashMap<>();
            for (String[] symbol : symbols) {
                if (!resolves(jar, cache, symbol)) {
                    return reject("game_symbol_missing",
                            String.join(" ", symbol));
                }
            }
        } catch (IOException | RuntimeException exception) {
            return reject("game_symbols_unreadable",
                    exception.getClass().getSimpleName());
        }
        return null;
    }

    static List<String[]> parseSymbols(InputStream stream) throws IOException {
        List<String[]> symbols = new ArrayList<>();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            String[] fields = line.split(" ", -1);
            boolean shape = ("C".equals(fields[0]) && fields.length == 2)
                    || (("M".equals(fields[0]) || "F".equals(fields[0]))
                            && fields.length == 4
                            && !fields[2].isEmpty() && !fields[3].isEmpty());
            if (!shape || !INTERNAL_NAME.matcher(fields[1]).matches()) {
                throw new IllegalArgumentException("symbol_line_invalid");
            }
            symbols.add(fields);
            if (symbols.size() > MAX_SYMBOLS) {
                throw new IllegalArgumentException("symbol_count_invalid");
            }
        }
        if (symbols.isEmpty()) {
            throw new IllegalArgumentException("symbol_record_empty");
        }
        return symbols;
    }

    private static boolean resolves(JarFile jar, Map<String, ClassNode> cache,
            String[] symbol) throws IOException {
        if ("C".equals(symbol[0])) {
            return load(jar, cache, symbol[1]) != null;
        }
        return hasMember(jar, cache, symbol[1], symbol[2], symbol[3],
                "M".equals(symbol[0]), 0);
    }

    private static boolean hasMember(JarFile jar,
            Map<String, ClassNode> cache, String owner, String name,
            String descriptor, boolean method, int depth) throws IOException {
        if (depth > MAX_HIERARCHY_DEPTH) {
            return false;
        }
        ClassNode node = load(jar, cache, owner);
        if (node == null) {
            return platformHasMember(owner, name, descriptor, method);
        }
        if (method) {
            for (MethodNode candidate : node.methods) {
                if (candidate.name.equals(name)
                        && candidate.desc.equals(descriptor)) {
                    return true;
                }
            }
            if ("<init>".equals(name)) {
                return false;
            }
        } else {
            for (FieldNode candidate : node.fields) {
                if (candidate.name.equals(name)
                        && candidate.desc.equals(descriptor)) {
                    return true;
                }
            }
        }
        if (node.superName != null && hasMember(jar, cache, node.superName,
                name, descriptor, method, depth + 1)) {
            return true;
        }
        for (String type : node.interfaces) {
            if (hasMember(jar, cache, type, name, descriptor, method,
                    depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static ClassNode load(JarFile jar, Map<String, ClassNode> cache,
            String internalName) throws IOException {
        if (cache.containsKey(internalName)) {
            return cache.get(internalName);
        }
        ClassNode node = null;
        JarEntry entry = jar.getJarEntry(internalName + ".class");
        if (entry != null && !entry.isDirectory()) {
            try (InputStream stream = jar.getInputStream(entry)) {
                byte[] bytes = stream.readNBytes(MAX_CLASS_BYTES + 1);
                if (bytes.length <= MAX_CLASS_BYTES) {
                    node = new ClassNode(Opcodes.ASM9);
                    new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE
                            | ClassReader.SKIP_DEBUG
                            | ClassReader.SKIP_FRAMES);
                }
            }
        }
        cache.put(internalName, node);
        return node;
    }

    private static boolean platformHasMember(String owner, String name,
            String descriptor, boolean method) {
        if (owner.startsWith("zombie/") || owner.startsWith("se/krka/")) {
            return false;
        }
        try {
            Class<?> type = Class.forName(owner.replace('/', '.'), false,
                    ClassLoader.getPlatformClassLoader());
            return platformHasMember(type, name, descriptor, method, 0);
        } catch (ClassNotFoundException | LinkageError exception) {
            return false;
        }
    }

    private static boolean platformHasMember(Class<?> type, String name,
            String descriptor, boolean method, int depth) {
        if (type == null || depth > MAX_HIERARCHY_DEPTH) {
            return false;
        }
        if (method && "<init>".equals(name)) {
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                if (Type.getConstructorDescriptor(constructor)
                        .equals(descriptor)) {
                    return true;
                }
            }
            return false;
        }
        if (method) {
            for (Method candidate : type.getDeclaredMethods()) {
                if (candidate.getName().equals(name)
                        && Type.getMethodDescriptor(candidate)
                                .equals(descriptor)) {
                    return true;
                }
            }
        } else {
            for (Field candidate : type.getDeclaredFields()) {
                if (candidate.getName().equals(name)
                        && Type.getDescriptor(candidate.getType())
                                .equals(descriptor)) {
                    return true;
                }
            }
        }
        if (platformHasMember(type.getSuperclass(), name, descriptor, method,
                depth + 1)) {
            return true;
        }
        for (Class<?> parent : type.getInterfaces()) {
            if (platformHasMember(parent, name, descriptor, method,
                    depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private static SMBRuntimeConstants.CertifiedProfile certified(
            String hash) {
        for (SMBRuntimeConstants.CertifiedProfile profile
                : SMBRuntimeConstants.CERTIFIED_PROFILES) {
            if (profile.gameJarSha256().equals(hash)) {
                return profile;
            }
        }
        return null;
    }

    private static Selection selection(
            SMBRuntimeConstants.CertifiedProfile profile) {
        return new Selection(CERTIFIED, profile.gameBuild(),
                profile.gameJarSha256(), profile.exposerClassSha256());
    }

    private static String reject(String code, String detail) {
        lastDetail = detail == null ? "" : detail;
        return code;
    }

    private static String normalizeHash(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
