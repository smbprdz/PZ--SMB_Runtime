package com.simbaproduz.smbruntime;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * The bytes a target class may be defined from, and which of them a leaf
 * signed for.
 *
 * <p>The JVM defines a game class from the first class path entry that holds
 * it, and a startup agent that runs before the Runtime may hand the JVM whole
 * class files of its own in place of those bytes. Since core 0.7.9 every
 * target has a list of candidates instead of one predicted input: the bytes
 * of the first class path copy (normally the game JAR entry), the file in the
 * directory named by {@value #AGENT_CLASS_ROOT_PROPERTY}, and the file in the
 * {@code overrides} directory of every startup agent already loaded from the
 * arrangement {@code <root>/agent/<name>.jar} with {@code <root>/overrides/}
 * beside it. No agent hash is pinned: the arrangement only says where to read,
 * and the bytes the JVM really hands over pick the output when the class is
 * defined. A candidate that is not the game JAR entry is a transform input
 * for a leaf only when that leaf's signed sidecar lists its SHA-256 for the
 * class, or marks the class {@code structural} and the leaf's own transform
 * applies to those bytes in preflight.</p>
 *
 * <p>The sidecar is {@code module-manifest-v4.json}, plus
 * {@code module-manifest-v5.json} when present (read only by core 0.7.9 and
 * later: the v4 entries plus an optional {@code "structural": true}). Each is
 * read next to the loaded module JAR, verified with the release key of the
 * running bootstrap, and must name the loaded leaf and its JAR digest. A v5
 * counts only next to a valid v4 that lists exactly the same classes and
 * digests; otherwise no alternative of that leaf is accepted.</p>
 */
final class SMBRuntimeTargetSources {
    static final String AGENT_CLASS_ROOT_PROPERTY = "smb.runtime.agentClassRoot";
    static final String MANIFEST_V4 = "module-manifest-v4.json";
    static final String SIGNATURE_V4 = "module-manifest-v4.sig";
    static final String MANIFEST_V4_SCHEMA = "smb-runtime-module-manifest-v4";
    static final String MANIFEST_V5 = "module-manifest-v5.json";
    static final String SIGNATURE_V5 = "module-manifest-v5.sig";
    static final String MANIFEST_V5_SCHEMA = "smb-runtime-module-manifest-v5";
    static final String AGENT_DIRECTORY = "agent";
    static final String OVERRIDES_DIRECTORY = "overrides";
    private static final String AGENT_PREFIX = "-javaagent:";
    private static final String TRUST_CLASS =
            "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeBootstrapTrust";
    private static final String TRUST_FIELD = "RELEASE_PUBLIC_KEY_X509_BASE64";
    private static final Set<String> V5_ENTRY_KEYS =
            Set.of("class", "sha256", "structural");
    private static final int MAX_MANIFEST_BYTES = 65_536;
    private static final int MAX_SIGNATURE_BYTES = 1_024;
    private static final int MAX_CLASS_BYTES = 16 * 1024 * 1024;
    private static final int MAX_HASHES_PER_CLASS = 8;
    private static final int MAX_AGENT_ROOTS = 4;
    private static volatile List<AgentRoot> agentRoots = List.of();
    private static volatile Set<String> coopCandidateHashes = Set.of();

    private SMBRuntimeTargetSources() {
    }

    /** Bytes of a class and where they were read from. */
    record Source(byte[] bytes, String origin) {
    }

    /** Where one candidate came from. */
    enum Kind {
        /** The entry of the admitted game JAR. */
        GAME,
        /** A copy earlier on the class path than the game JAR. */
        CLASS_PATH,
        /** A class file a startup agent hands over. */
        AGENT
    }

    /** One possible input of a target class. */
    record Candidate(byte[] bytes, String origin, Kind kind) {
    }

    /**
     * A startup agent already loaded from the arrangement
     * {@code <root>/agent/<name>.jar}, the digest its JAR had at startup and
     * its {@code <root>/overrides} directory.
     */
    record AgentRoot(Path agentJar, String agentSha256, Path overrides) {
    }

    /**
     * Signed alternatives of one leaf: SHA-256 values accepted per target
     * class, the classes it marked {@code structural}, and how the sidecar
     * was judged ({@code signed}, {@code signed_v5}, {@code absent} or the
     * refusal code).
     */
    record Alternatives(Map<String, Set<String>> byClass,
            Set<String> structuralClasses, String status) {
        boolean accepts(String internalName, String sha256) {
            Set<String> hashes = byClass.get(internalName);
            return hashes != null && hashes.contains(sha256);
        }

        boolean structural(String internalName) {
            return structuralClasses.contains(internalName);
        }
    }

    /**
     * Selects the override directory of every startup agent already loaded
     * from the arrangement {@code <root>/agent/<name>.jar} next to
     * {@code <root>/overrides}. Only an agent whose premain already ran (a
     * class of its JAR is defined by the system loader) qualifies, so an
     * agent scheduled after the Runtime cannot select preflight inputs. No
     * hash of the agent is required; its digest at startup is remembered for
     * the hosted server.
     */
    static void selectAgentClassRoots(Instrumentation instrumentation) {
        agentRoots = List.of();
        LinkedHashMap<Path, Path> arranged = new LinkedHashMap<>();
        for (String argument : inputArguments()) {
            Path agent = agentJarOf(argument);
            Path overrides = agent == null ? null : arrangedOverrides(agent);
            if (overrides != null && arranged.size() < MAX_AGENT_ROOTS) {
                arranged.putIfAbsent(agent, overrides);
            }
        }
        if (arranged.isEmpty() || instrumentation == null) {
            return;
        }
        LinkedHashSet<Path> started = new LinkedHashSet<>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getClassLoader() != ClassLoader.getSystemClassLoader()) {
                continue;
            }
            try {
                Path jar = codeSourceJar(type);
                if (jar == null) {
                    continue;
                }
                for (Path agent : arranged.keySet()) {
                    if (samePath(agent, jar)) {
                        started.add(agent);
                    }
                }
            } catch (Exception ignored) {
                // A class can have no file-based source.
            }
        }
        ArrayList<AgentRoot> result = new ArrayList<>();
        for (Map.Entry<Path, Path> entry : arranged.entrySet()) {
            Path agent = entry.getKey();
            if (!started.contains(agent)) {
                SMBRuntimeReport.event("agent_class_source_skipped",
                        "agent", agent.toString(), "reason", "premain_not_loaded");
                continue;
            }
            try {
                String digest = SMBRuntimeHash.sha256(agent);
                Path overrides = entry.getValue().toRealPath();
                result.add(new AgentRoot(agent, digest, overrides));
                SMBRuntimeReport.event("agent_class_source_selected",
                        "agent", agent.toString(), "agentSha256", digest,
                        "overrides", overrides.toString());
            } catch (IOException exception) {
                SMBRuntimeReport.event("agent_class_source_skipped",
                        "agent", agent.toString(), "reason", "unreadable");
            }
        }
        agentRoots = List.copyOf(result);
    }

    /** Agents selected at startup, for the hosted server and tests. */
    static List<AgentRoot> agentRoots() {
        return agentRoots;
    }

    static void agentRootsForTest(List<AgentRoot> roots) {
        agentRoots = roots == null ? List.of() : List.copyOf(roots);
    }

    /**
     * The {@code overrides} directory beside an agent JAR placed as
     * {@code <root>/agent/<name>.jar}, or {@code null}. Links are not
     * followed and a missing directory selects nothing.
     */
    static Path arrangedOverrides(Path agent) {
        try {
            Path name = agent.getFileName();
            Path agentDirectory = agent.getParent();
            Path root = agentDirectory == null ? null : agentDirectory.getParent();
            if (name == null || root == null
                    || !name.toString().toLowerCase(Locale.ROOT).endsWith(".jar")
                    || agentDirectory.getFileName() == null
                    || !AGENT_DIRECTORY.equalsIgnoreCase(
                            agentDirectory.getFileName().toString())
                    || !Files.isRegularFile(agent, LinkOption.NOFOLLOW_LINKS)) {
                return null;
            }
            Path overrides = root.resolve(OVERRIDES_DIRECTORY);
            if (!Files.isDirectory(overrides, LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(overrides)) {
                return null;
            }
            return overrides;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /** The JAR of a {@code -javaagent:} argument, resolved as the JVM does. */
    static Path agentJarOf(String argument) {
        if (argument == null || !argument.startsWith(AGENT_PREFIX)) {
            return null;
        }
        String value = argument.substring(AGENT_PREFIX.length());
        int options = value.indexOf('=');
        if (options >= 0) {
            value = value.substring(0, options);
        }
        if (value.isBlank()) {
            return null;
        }
        try {
            return Path.of(value).toAbsolutePath().normalize();
        } catch (InvalidPathException invalid) {
            return null;
        }
    }

    private static List<String> inputArguments() {
        try {
            return ManagementFactory.getRuntimeMXBean().getInputArguments();
        } catch (Throwable throwable) {
            if (throwable instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            return List.of();
        }
    }

    private static boolean samePath(Path left, Path right) {
        if (left.equals(right)) {
            return true;
        }
        try {
            return left.toRealPath().equals(right.toRealPath());
        } catch (IOException | RuntimeException exception) {
            return false;
        }
    }

    /**
     * Every distinct input the JVM may define this class from: the first
     * class path copy (kind {@link Kind#GAME} when it equals
     * {@code gameBytes}), then the file the declared agent directory holds,
     * then the file of each selected agent's {@code overrides} directory.
     * When no class path entry has the class, the game JAR entry stands in
     * for it. Identical bytes appear once, with their first origin.
     */
    static List<Candidate> candidates(String internalName, byte[] gameBytes)
            throws IOException {
        String resource = internalName + ".class";
        ArrayList<Candidate> result = new ArrayList<>();
        Source base = fromClassPath(resource);
        if (base == null) {
            if (gameBytes != null) {
                add(result, new Candidate(gameBytes.clone(), "game-jar", Kind.GAME));
            }
        } else if (gameBytes != null && Arrays.equals(base.bytes(), gameBytes)) {
            add(result, new Candidate(base.bytes(), base.origin(), Kind.GAME));
        } else {
            add(result, new Candidate(base.bytes(), base.origin(), Kind.CLASS_PATH));
        }
        Source declared = fromAgentClassRoot(resource);
        if (declared != null) {
            add(result, new Candidate(declared.bytes(), declared.origin(), Kind.AGENT));
        }
        for (AgentRoot root : agentRoots) {
            Source arranged = fromDirectory(root.overrides(), resource, "agent:");
            if (arranged != null) {
                add(result, new Candidate(arranged.bytes(), arranged.origin(), Kind.AGENT));
            }
        }
        return List.copyOf(result);
    }

    private static void add(List<Candidate> result, Candidate candidate) {
        for (Candidate existing : result) {
            if (Arrays.equals(existing.bytes(), candidate.bytes())) {
                return;
            }
        }
        result.add(candidate);
    }

    /**
     * Remembers the digests of the Host server launcher candidates that are
     * not the game JAR entry, so its transformer can recognise them at load
     * without reading files.
     */
    static void rememberCoopCandidates(Path gameJar) {
        LinkedHashSet<String> hashes = new LinkedHashSet<>();
        try {
            byte[] gameBytes = readJarEntry(gameJar,
                    SMBRuntimeConstants.COOP_MASTER_CLASS + ".class");
            for (Candidate candidate : candidates(
                    SMBRuntimeConstants.COOP_MASTER_CLASS, gameBytes)) {
                if (candidate.kind() != Kind.GAME) {
                    hashes.add(sha256(candidate.bytes()));
                }
            }
        } catch (IOException | RuntimeException exception) {
            SMBRuntimeReport.event("coop_candidates_unreadable",
                    "detail", exception.getClass().getSimpleName());
        }
        coopCandidateHashes = Set.copyOf(hashes);
    }

    static boolean isCoopCandidate(String sha256) {
        return sha256 != null && coopCandidateHashes.contains(
                sha256.toUpperCase(Locale.ROOT));
    }

    static void coopCandidatesForTest(Set<String> hashes) {
        coopCandidateHashes = hashes == null ? Set.of() : Set.copyOf(hashes);
    }

    /**
     * The class file the declared agent directory holds for this class,
     * otherwise the first entry of {@code java.class.path} that holds it.
     * Kept for tools and tests that ask for one input.
     *
     * @return the bytes and their origin, or {@code null} when no entry has it
     */
    static Source effective(String internalName) throws IOException {
        String resource = internalName + ".class";
        Source fromAgent = fromAgentClassRoot(resource);
        if (fromAgent != null) {
            return fromAgent;
        }
        return fromClassPath(resource);
    }

    /**
     * The first entry of {@code java.class.path} that holds the resource,
     * read as the application class loader would: directories by file,
     * archives by entry, relative entries against {@code user.dir}.
     */
    private static Source fromClassPath(String resource) throws IOException {
        Path base = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath();
        String classPath = System.getProperty("java.class.path", "");
        for (String raw : classPath.split(File.pathSeparator, -1)) {
            Path entry;
            try {
                entry = base.resolve(raw.isEmpty() ? "." : raw).normalize();
            } catch (InvalidPathException invalid) {
                continue;
            }
            if (Files.isDirectory(entry)) {
                Path file = entry.resolve(resource.replace('/', File.separatorChar));
                if (Files.isRegularFile(file)) {
                    return new Source(readLimited(Files.newInputStream(file)),
                            file.toString());
                }
                continue;
            }
            if (!Files.isRegularFile(entry)) {
                continue;
            }
            JarFile jar;
            try {
                jar = new JarFile(entry.toFile(), false);
            } catch (IOException notAnArchive) {
                continue;
            }
            try (jar) {
                JarEntry found = jar.getJarEntry(resource);
                if (found != null && !found.isDirectory()) {
                    return new Source(readLimited(jar.getInputStream(found)),
                            entry + "!/" + resource);
                }
            }
        }
        return null;
    }

    /**
     * A regular file (no link) for this class inside the directory an active
     * startup agent named, or {@code null}. A blank, missing or linked
     * directory, or a name that leaves it, reads nothing.
     */
    private static Source fromAgentClassRoot(String resource) throws IOException {
        String declared = System.getProperty(AGENT_CLASS_ROOT_PROPERTY);
        if (declared == null || declared.isBlank()) {
            return null;
        }
        Path root;
        try {
            root = Path.of(declared.trim()).toAbsolutePath().normalize();
        } catch (RuntimeException invalid) {
            return null;
        }
        return fromDirectory(root, resource, "agent:");
    }

    private static Source fromDirectory(Path root, String resource, String prefix)
            throws IOException {
        if (root == null || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        Path file = root.resolve(resource.replace('/', File.separatorChar)).normalize();
        if (!file.startsWith(root)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            return null;
        }
        return new Source(readLimited(Files.newInputStream(file)), prefix + file);
    }

    private static byte[] readJarEntry(Path gameJar, String resource)
            throws IOException {
        if (gameJar == null || !Files.isRegularFile(gameJar)) {
            return null;
        }
        try (JarFile jar = new JarFile(gameJar.toFile(), false)) {
            JarEntry entry = jar.getJarEntry(resource);
            if (entry == null || entry.isDirectory()) {
                return null;
            }
            return readLimited(jar.getInputStream(entry));
        }
    }

    /**
     * The signed per-class alternatives of the leaf whose entry point is
     * {@code moduleType}: the v5 sidecar when either of its files is present,
     * otherwise the v4 sidecar.
     */
    static Alternatives signedAlternatives(Class<?> moduleType,
            String moduleId) {
        try {
            Path moduleJar = codeSourceJar(moduleType);
            if (moduleJar == null) {
                return refused("module_jar_unknown");
            }
            Path directory = moduleJar.getParent();
            boolean v5 = Files.exists(directory.resolve(MANIFEST_V5),
                    LinkOption.NOFOLLOW_LINKS)
                    || Files.exists(directory.resolve(SIGNATURE_V5),
                    LinkOption.NOFOLLOW_LINKS);
            Alternatives v4 = readSidecar(moduleJar, moduleId, MANIFEST_V4,
                    SIGNATURE_V4, MANIFEST_V4_SCHEMA, "v4", "signed");
            if (!v5) {
                return v4;
            }
            if (!"signed".equals(v4.status())) {
                return refused("v5_without_valid_v4");
            }
            Alternatives sidecar = readSidecar(moduleJar, moduleId, MANIFEST_V5,
                    SIGNATURE_V5, MANIFEST_V5_SCHEMA, "v5", "signed_v5");
            if (!"signed_v5".equals(sidecar.status())) {
                return sidecar;
            }
            // Both sidecars already name this module and its JAR digest; the
            // v5 must also list exactly the classes and digests of the v4,
            // so it can only add the structural marks.
            if (!sidecar.byClass().equals(v4.byClass())) {
                return refused("v5_v4_mismatch");
            }
            return sidecar;
        } catch (Throwable throwable) {
            if (throwable instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            return refused("v4_unreadable");
        }
    }

    private static Alternatives readSidecar(Path moduleJar, String moduleId,
            String manifestName, String signatureName, String schema,
            String label, String signedStatus) {
        try {
            Path directory = moduleJar.getParent();
            Path manifest = directory.resolve(manifestName);
            Path signature = directory.resolve(signatureName);
            boolean hasManifest = Files.isRegularFile(manifest,
                    LinkOption.NOFOLLOW_LINKS);
            boolean hasSignature = Files.isRegularFile(signature,
                    LinkOption.NOFOLLOW_LINKS);
            if (!hasManifest && !hasSignature) {
                return refused("absent");
            }
            if (!hasManifest || !hasSignature) {
                return refused(label + "_incomplete");
            }
            byte[] manifestBytes = readLimited(Files.newInputStream(manifest),
                    MAX_MANIFEST_BYTES);
            byte[] signatureText = readLimited(Files.newInputStream(signature),
                    MAX_SIGNATURE_BYTES);
            PublicKey key = trustedKey();
            if (key == null) {
                return refused("trust_key_unavailable");
            }
            byte[] signatureBytes;
            try {
                signatureBytes = Base64.getDecoder().decode(
                        new String(signatureText, StandardCharsets.US_ASCII).trim());
            } catch (IllegalArgumentException invalid) {
                return refused(label + "_signature_invalid");
            }
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(manifestBytes);
            boolean valid;
            try {
                valid = verifier.verify(signatureBytes);
            } catch (SignatureException malformed) {
                // A signature that does not even decode (an invalid curve
                // point, for one) is a bad signature, not an unreadable file.
                valid = false;
            }
            if (!valid) {
                return refused(label + "_signature_invalid");
            }
            Object parsed = SMBRuntimeJson.parse(
                    new String(manifestBytes, StandardCharsets.UTF_8));
            if (!(parsed instanceof Map<?, ?> root)
                    || !schema.equals(root.get("schema"))) {
                return refused(label + "_schema_invalid");
            }
            if (!moduleId.equals(root.get("moduleId"))) {
                return refused(label + "_module_mismatch");
            }
            Object declaredJar = root.get("moduleJarSha256");
            if (!(declaredJar instanceof String declared)
                    || !declared.equalsIgnoreCase(sha256(moduleJar))) {
                return refused(label + "_module_jar_mismatch");
            }
            if (!(root.get("targetClasses") instanceof List<?> entries)) {
                return refused(label + "_target_classes_invalid");
            }
            boolean v5 = MANIFEST_V5_SCHEMA.equals(schema);
            LinkedHashMap<String, Set<String>> byClass = new LinkedHashMap<>();
            LinkedHashSet<String> structural = new LinkedHashSet<>();
            for (Object entry : entries) {
                if (!(entry instanceof Map<?, ?> item)
                        || !(item.get("class") instanceof String className)
                        || !(item.get("sha256") instanceof List<?> hashes)
                        || hashes.isEmpty()
                        || hashes.size() > MAX_HASHES_PER_CLASS
                        || byClass.containsKey(className)) {
                    return refused(label + "_target_classes_invalid");
                }
                if (v5) {
                    HashSet<Object> keys = new HashSet<>(item.keySet());
                    keys.removeAll(V5_ENTRY_KEYS);
                    Object flag = item.get("structural");
                    if (!keys.isEmpty() || (item.containsKey("structural")
                            && !(flag instanceof Boolean))) {
                        return refused(label + "_target_classes_invalid");
                    }
                    if (Boolean.TRUE.equals(flag)) {
                        structural.add(className);
                    }
                }
                LinkedHashSet<String> accepted = new LinkedHashSet<>();
                for (Object hash : hashes) {
                    if (!(hash instanceof String text)
                            || !text.matches("[0-9A-Fa-f]{64}")) {
                        return refused(label + "_target_classes_invalid");
                    }
                    accepted.add(text.toUpperCase(Locale.ROOT));
                }
                byClass.put(className, Collections.unmodifiableSet(accepted));
            }
            return new Alternatives(Collections.unmodifiableMap(byClass),
                    Collections.unmodifiableSet(structural), signedStatus);
        } catch (Throwable throwable) {
            if (throwable instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            return refused(label + "_unreadable");
        }
    }

    static String sha256(byte[] value) {
        try {
            return HexFormat.of().withUpperCase().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value));
        } catch (Exception exception) {
            throw new IllegalStateException("sha256_unavailable", exception);
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[65_536];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().withUpperCase().formatHex(digest.digest());
    }

    private static Alternatives refused(String status) {
        return new Alternatives(Map.of(), Set.of(), status);
    }

    private static Path codeSourceJar(Class<?> moduleType) throws Exception {
        CodeSource source = moduleType.getProtectionDomain().getCodeSource();
        URL location = source == null ? null : source.getLocation();
        if (location == null || !"file".equalsIgnoreCase(location.getProtocol())) {
            return null;
        }
        Path path = Path.of(location.toURI()).toAbsolutePath().normalize();
        return Files.isRegularFile(path) ? path : null;
    }

    /** The release key the running bootstrap trusts; {@code null} when it cannot be read. */
    private static PublicKey trustedKey() {
        try {
            ClassLoader loader = SMBRuntimeTargetSources.class.getClassLoader();
            Class<?> trust = Class.forName(TRUST_CLASS, false,
                    loader == null ? ClassLoader.getSystemClassLoader() : loader);
            Field field = trust.getDeclaredField(TRUST_FIELD);
            field.setAccessible(true);
            Object value = field.get(null);
            if (!(value instanceof String encoded) || encoded.isBlank()
                    || encoded.startsWith("__")) {
                return null;
            }
            return KeyFactory.getInstance("Ed25519").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(encoded.trim())));
        } catch (Throwable throwable) {
            if (throwable instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            return null;
        }
    }

    private static byte[] readLimited(InputStream stream) throws IOException {
        return readLimited(stream, MAX_CLASS_BYTES);
    }

    private static byte[] readLimited(InputStream stream, int limit)
            throws IOException {
        try (InputStream input = stream) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                if (output.size() + count > limit) {
                    throw new IOException("input too large");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }
}
