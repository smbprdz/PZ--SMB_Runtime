package com.simbaproduz.smbruntime.bootstrap;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

final class SMBRuntimeBootstrap {
    private static final String VERSION = "0.4.0";
    private static final long RUNTIME_PROTOCOL = 2L;
    private static final long MODULE_PROTOCOL_LEGACY = 1L;
    private static final long MODULE_PROTOCOL_CURRENT = 2L;
    private static final String CONFIG_SCHEMA = "smb-runtime-bootstrap-config-v2";
    private static final String CORE_SCHEMA = "smb-runtime-core-manifest-v1";
    private static final String CORE_SCHEMA_V2 = "smb-runtime-core-manifest-v2";
    private static final String MODULE_SCHEMA_V3 =
            "smb-runtime-module-manifest-v3";
    private static final String MODULE_SCHEMA_V4 =
            "smb-runtime-module-manifest-v4";
    private static final int MAX_TARGET_CLASS_HASHES = 8;
    private static final int MAX_GAME_CLASS_BYTES = 16 * 1024 * 1024;
    private static final String GAME_PROFILE_CERTIFIED = "certified";
    private static final String GAME_PROFILE_STRUCTURAL = "structural";
    private static final String UNCERTIFIED_BUILD = "uncertified";
    private static final String POLICY_REJECT = "reject";
    private static final String POLICY_STRUCTURAL = "structural";
    private static final int MAX_GAME_PROFILES = 16;
    private static final String MODULE_SCHEMA_V1 =
            "smb-runtime-module-manifest-v1";
    private static final String MODULE_SCHEMA_V2 =
            "smb-runtime-module-manifest-v2";
    private static final String MODULE_COMPATIBILITY_TRANSFORM = "transform";
    private static final String MODULE_COMPATIBILITY_RUNTIME_ABI =
            "runtime-abi";
    private static final String PRODUCT_ID = "com.simbaproduz.smb-runtime";
    private static final String MODULE_PRODUCT_ID =
            "com.simbaproduz.smb-runtime-module";
    private static final String CONFIG_NAME = "bootstrap-config.json";
    private static final String CORE_MANIFEST_NAME = "core-manifest.json";
    private static final String CORE_SIGNATURE_NAME = "core-manifest.sig";
    private static final String CORE_MANIFEST_V2_NAME = "core-manifest-v2.json";
    private static final String CORE_SIGNATURE_V2_NAME = "core-manifest-v2.sig";
    private static final String MODULE_MANIFEST_V3_NAME =
            "module-manifest-v3.json";
    private static final String MODULE_SIGNATURE_V3_NAME =
            "module-manifest-v3.sig";
    private static final String MODULE_MANIFEST_V4_NAME =
            "module-manifest-v4.json";
    private static final String MODULE_SIGNATURE_V4_NAME =
            "module-manifest-v4.sig";
    private static final String CORE_JAR_NAME = "SMB_Runtime-core.jar";
    private static final String MODULE_MANIFEST_NAME = "module-manifest.json";
    private static final String MODULE_SIGNATURE_NAME = "module-manifest.sig";
    private static final String MODULE_MANIFEST_V2_NAME =
            "module-manifest-v2.json";
    private static final String MODULE_SIGNATURE_V2_NAME =
            "module-manifest-v2.sig";
    private static final String MODULE_JAR_NAME = "SMB_Runtime-module.jar";
    private static final String ACCEPTED_STATE_NAME = "accepted-core.state";
    private static final String CORE_ENTRYPOINT =
            "com.simbaproduz.smbruntime.SMBRuntimeAgent";
    private static final int MAX_JSON_BYTES = 32 * 1024;
    private static final int MAX_SIGNATURE_BYTES = 512;
    private static final Pattern HASH_PATTERN = Pattern.compile("[0-9A-F]{64}");
    private static final Pattern VERSION_PATTERN =
            Pattern.compile("[0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5}");
    private static final Pattern BUILD_PATTERN =
            Pattern.compile("[0-9]{1,4}\\.[0-9]{1,4}(?:\\.[0-9]{1,4})?");
    private static final Pattern CAPABILITY_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");
    private static final Pattern MODULE_ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]{2,127}");
    private static final Pattern MOD_ID_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{1,63}");
    private static final Pattern ENTRYPOINT_PATTERN = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+");
    private static final int MAX_MODULE_ROOTS = 8;
    private static final int MAX_DISCOVERY_DIRECTORIES = 1024;
    private static final int MAX_MODULES = 64;
    private static final int MAX_MODULE_TARGETS = 128;
    private static final long MAX_MODULE_JAR_BYTES = 32L * 1024L * 1024L;
    private static final int MAX_MODULE_JAR_ENTRIES = 4096;
    private static final long MAX_MODULE_ENTRY_BYTES = 16L * 1024L * 1024L;
    private static final long MAX_MODULE_EXPANDED_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_MODULE_ENTRY_NAME_CHARS = 1024;
    private static final String FIRST_PARTY_CLASS_PREFIX = "com/simbaproduz/";
    private static final List<String> FORBIDDEN_CLASS_PREFIXES = List.of(
            "zombie/", "se/krka/", "org/lwjgl/", "org/objectweb/asm/",
            "com/simbaproduz/smbruntime/");
    private static final Set<String> EXECUTABLE_RESOURCE_EXTENSIONS = Set.of(
            ".bat", ".bash", ".cmd", ".com", ".cpl", ".dll", ".dylib",
            ".exe", ".hta", ".jar", ".jmod", ".jnilib", ".js", ".ksh",
            ".lua", ".msi", ".pl", ".ps1", ".psm1", ".py", ".pyw",
            ".rb", ".scr", ".sh", ".so", ".sys", ".vbs", ".wasm",
            ".wsf", ".zsh", ".zip");
    private static final AtomicBoolean STARTED = new AtomicBoolean();
    private static final List<JarFile> ATTACHED_JARS =
            Collections.synchronizedList(new ArrayList<>());

    private SMBRuntimeBootstrap() {
    }

    static void start(Instrumentation instrumentation) {
        if (!STARTED.compareAndSet(false, true)) {
            event("bootstrap_already_started");
            return;
        }
        try {
            require(instrumentation != null, "instrumentation_missing");
            Path bootstrapJar = locateOwnJar();
            requireSafeRegularFile(bootstrapJar, "bootstrap_jar_unsafe");
            Path bootstrapRoot = bootstrapJar.getParent();
            requireSafeDirectory(bootstrapRoot, "bootstrap_root_unsafe");

            Path configPath = bootstrapRoot.resolve(CONFIG_NAME).normalize();
            requireChild(bootstrapRoot, configPath, "config_path_unsafe");
            requireSafeRegularFile(configPath, "config_missing_or_unsafe");
            Map<String, Object> config = parseObject(readLimited(configPath,
                    MAX_JSON_BYTES, "config_too_large"), "config_invalid");
            BootstrapConfig bootstrapConfig = BootstrapConfig.parse(config);
            Path coreRoot = bootstrapConfig.coreRoot;

            CoreManifestFiles manifestFiles = locateCoreManifest(coreRoot);
            Path coreJar = coreRoot.resolve(CORE_JAR_NAME).normalize();
            requireChild(coreRoot, coreJar, "core_jar_path_unsafe");
            requireSafeRegularFile(coreJar, "core_jar_missing_or_unsafe");
            CoreManifest manifest = readCoreManifest(manifestFiles);
            GameSelection game = selectGame(manifest);
            verifyCoreJar(coreJar, manifest);
            verifyAndAdvanceState(bootstrapRoot, manifest);
            List<ModulePlan> modules = discoverModules(
                    bootstrapConfig.moduleSearchRoots, manifest, game);
            loadCore(instrumentation, coreJar, manifest, game, modules);
            event("bootstrap_core_loaded", "coreVersion", manifest.coreVersion,
                    "releaseSequence", Long.toString(manifest.releaseSequence),
                    "capabilities", String.join(",", manifest.capabilities),
                    "modules", Integer.toString(modules.size()));
        } catch (BootstrapFailure failure) {
            failure(failure.code);
        } catch (Throwable throwable) {
            failure("bootstrap_internal_error");
            if (Boolean.getBoolean("smb.runtime.bootstrap.verbose")) {
                System.err.println("[SMB Runtime Bootstrap] diagnostic="
                        + throwable.getClass().getName());
            }
        }
    }

    /**
     * Verifies the signed runtime bundle for the application class-loader
     * route.  The official launcher constructs the configured system loader
     * before a javaagent can run, so this path deliberately has no
     * Instrumentation dependency.  A failed verification disables only SMB
     * Runtime and leaves the game's original class path untouched.
     */
    static ClassLoaderPlan prepareClassLoader() {
        try {
            Path bootstrapJar = locateOwnJar();
            requireSafeRegularFile(bootstrapJar, "bootstrap_jar_unsafe");
            Path bootstrapRoot = bootstrapJar.getParent();
            requireSafeDirectory(bootstrapRoot, "bootstrap_root_unsafe");

            Path configPath = bootstrapRoot.resolve(CONFIG_NAME).normalize();
            requireChild(bootstrapRoot, configPath, "config_path_unsafe");
            requireSafeRegularFile(configPath, "config_missing_or_unsafe");
            Map<String, Object> config = parseObject(readLimited(configPath,
                    MAX_JSON_BYTES, "config_too_large"), "config_invalid");
            BootstrapConfig bootstrapConfig = BootstrapConfig.parse(config);
            Path coreRoot = bootstrapConfig.coreRoot;
            CoreManifestFiles manifestFiles = locateCoreManifest(coreRoot);
            Path coreJar = coreRoot.resolve(CORE_JAR_NAME).normalize();
            requireChild(coreRoot, coreJar, "core_jar_path_unsafe");
            requireSafeRegularFile(coreJar, "core_jar_missing_or_unsafe");
            CoreManifest manifest = readCoreManifest(manifestFiles);
            GameSelection game = selectGame(manifest);
            verifyCoreJar(coreJar, manifest);
            verifyAndAdvanceState(bootstrapRoot, manifest);
            List<ModulePlan> modules = discoverModules(
                    bootstrapConfig.moduleSearchRoots, manifest, game);
            event("bootstrap_classloader_ready", "coreVersion", manifest.coreVersion,
                    "releaseSequence", Long.toString(manifest.releaseSequence),
                    "gameProfile", game.status, "gameBuild", game.gameBuild,
                    "modules", Integer.toString(modules.size()));
            return new ClassLoaderPlan(coreJar, game, manifest.coreVersion,
                    modules);
        } catch (BootstrapFailure failure) {
            failure("classloader_" + failure.code);
        } catch (Throwable throwable) {
            failure("classloader_internal_error");
            if (Boolean.getBoolean("smb.runtime.bootstrap.verbose")) {
                System.err.println("[SMB Runtime Bootstrap] classloader_diagnostic="
                        + throwable.getClass().getName());
            }
        }
        return null;
    }

    private static Path locateOwnJar() throws Exception {
        URI location = SMBRuntimeBootstrapAgent.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI();
        Path path = Path.of(location).toAbsolutePath().normalize();
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
                "bootstrap_not_a_jar");
        return path;
    }

    private static void verifySignature(byte[] manifestBytes,
            byte[] signatureBytes, String subject) throws Exception {
        String encodedKey = SMBRuntimeBootstrapTrust
                .RELEASE_PUBLIC_KEY_X509_BASE64;
        require(!encodedKey.startsWith("__SMB_RUNTIME_"),
                "release_key_not_embedded");
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new BootstrapFailure("release_key_invalid");
        }
        PublicKey publicKey = KeyFactory.getInstance("Ed25519")
                .generatePublic(new X509EncodedKeySpec(keyBytes));
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(publicKey);
        verifier.update(manifestBytes);
        require(verifier.verify(signatureBytes),
                subject + "_signature_invalid");
    }

    private static byte[] decodeSignature(byte[] encodedBytes, String subject)
            throws BootstrapFailure {
        String encoded = decodeUtf8(encodedBytes,
                subject + "_signature_encoding_invalid").trim();
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded);
            require(decoded.length == 64,
                    subject + "_signature_length_invalid");
            return decoded;
        } catch (IllegalArgumentException exception) {
            throw new BootstrapFailure(
                    subject + "_signature_encoding_invalid");
        }
    }

    /**
     * Picks the signed core manifest. {@code core-manifest-v2.json} with its
     * signature is preferred; without either file the v1 pair is used, which
     * keeps rollback to a previously published core possible. A half-present
     * v2 pair fails closed and never falls back to v1.
     */
    private static CoreManifestFiles locateCoreManifest(Path coreRoot)
            throws Exception {
        Path manifestV2 = coreRoot.resolve(CORE_MANIFEST_V2_NAME).normalize();
        Path signatureV2 = coreRoot.resolve(CORE_SIGNATURE_V2_NAME).normalize();
        requireChild(coreRoot, manifestV2, "core_manifest_v2_path_unsafe");
        requireChild(coreRoot, signatureV2, "core_signature_v2_path_unsafe");
        boolean hasManifestV2 = Files.exists(manifestV2,
                LinkOption.NOFOLLOW_LINKS);
        boolean hasSignatureV2 = Files.exists(signatureV2,
                LinkOption.NOFOLLOW_LINKS);
        require(hasManifestV2 == hasSignatureV2, "core_manifest_v2_incomplete");
        if (hasManifestV2) {
            requireSafeRegularFile(manifestV2,
                    "core_manifest_v2_missing_or_unsafe");
            requireSafeRegularFile(signatureV2,
                    "core_signature_v2_missing_or_unsafe");
            return new CoreManifestFiles(manifestV2, signatureV2, true);
        }
        Path manifestPath = coreRoot.resolve(CORE_MANIFEST_NAME).normalize();
        Path signaturePath = coreRoot.resolve(CORE_SIGNATURE_NAME).normalize();
        requireChild(coreRoot, manifestPath, "core_manifest_path_unsafe");
        requireChild(coreRoot, signaturePath, "core_signature_path_unsafe");
        requireSafeRegularFile(manifestPath, "core_manifest_missing_or_unsafe");
        requireSafeRegularFile(signaturePath, "core_signature_missing_or_unsafe");
        return new CoreManifestFiles(manifestPath, signaturePath, false);
    }

    private static CoreManifest readCoreManifest(CoreManifestFiles files)
            throws Exception {
        String label = files.v2 ? "core_v2" : "core";
        byte[] manifestBytes = readLimited(files.manifest, MAX_JSON_BYTES,
                "core_manifest_too_large");
        byte[] signatureBytes = decodeSignature(readLimited(files.signature,
                MAX_SIGNATURE_BYTES, "core_signature_too_large"), label);
        verifySignature(manifestBytes, signatureBytes, label);
        CoreManifest manifest = CoreManifest.parse(parseObject(manifestBytes,
                "core_manifest_invalid"), files.v2);
        manifest.validateCompatibility();
        return manifest;
    }

    /**
     * Selects the game profile for the JAR the game is running. A hash listed
     * in the signed manifest is {@code certified}; any other hash is
     * {@code structural} only when the manifest's policy allows it.
     */
    private static GameSelection selectGame(CoreManifest manifest)
            throws Exception {
        Path gameJar = locateGameJar();
        requireSafeRegularFile(gameJar, "game_jar_missing_or_unsafe");
        String hash = sha256(gameJar);
        for (GameProfile profile : manifest.gameProfiles) {
            if (profile.gameJarSha256.equals(hash)) {
                event("bootstrap_game_profile", "profile",
                        GAME_PROFILE_CERTIFIED, "gameBuild", profile.gameBuild);
                return new GameSelection(gameJar, GAME_PROFILE_CERTIFIED,
                        profile.gameBuild, hash);
            }
        }
        require(POLICY_STRUCTURAL.equals(manifest.uncertifiedGamePolicy),
                "game_jar_hash_mismatch");
        event("bootstrap_game_profile", "profile", GAME_PROFILE_STRUCTURAL,
                "gameBuild", UNCERTIFIED_BUILD, "gameJarSha256", hash);
        return new GameSelection(gameJar, GAME_PROFILE_STRUCTURAL,
                UNCERTIFIED_BUILD, hash);
    }

    private static Path locateGameJar() {
        String configured = System.getProperty("smb.runtime.gameJar", "").trim();
        Path gameJar;
        if (configured.isEmpty()) {
            Path workingDirectoryJar = Path.of(System.getProperty("user.dir", "."),
                    "projectzomboid.jar").toAbsolutePath().normalize();
            Path javaHomeJar = Path.of(System.getProperty("java.home", "."), "..",
                    "projectzomboid.jar").toAbsolutePath().normalize();
            gameJar = Files.isRegularFile(workingDirectoryJar,
                    LinkOption.NOFOLLOW_LINKS) ? workingDirectoryJar : javaHomeJar;
        } else {
            gameJar = Path.of(configured).toAbsolutePath().normalize();
        }
        return gameJar;
    }

    private static void verifyCoreJar(Path coreJar, CoreManifest manifest)
            throws Exception {
        require(manifest.coreJarSha256.equals(sha256(coreJar)),
                "core_jar_hash_mismatch");
        try (JarFile jar = new JarFile(coreJar.toFile(), true)) {
            require(jar.getEntry(CORE_ENTRYPOINT.replace('.', '/') + ".class") != null,
                    "core_entrypoint_missing");
            require(jar.getManifest() != null, "core_jar_manifest_missing");
            Attributes attributes = jar.getManifest().getMainAttributes();
            require(attributes.getValue(Attributes.Name.CLASS_PATH) == null,
                    "core_jar_class_path_forbidden");
            require("true".equals(attributes.getValue("SMB-Runtime-Core")),
                    "core_jar_identity_invalid");
            require("com.simbaproduz".equals(
                    attributes.getValue("Implementation-Vendor-Id")),
                    "core_jar_vendor_invalid");
        }
    }

    private static List<ModulePlan> discoverModules(
            List<Path> searchRoots, CoreManifest coreManifest,
            GameSelection game) {
        LinkedHashSet<Path> moduleDirectories = new LinkedHashSet<>();
        for (Path root : searchRoots) {
            if (moduleDirectories.size() >= MAX_DISCOVERY_DIRECTORIES) {
                break;
            }
            collectModuleDirectories(root, moduleDirectories);
        }

        LinkedHashMap<String, ModulePlan> selected = new LinkedHashMap<>();
        HashSet<String> conflicted = new HashSet<>();
        for (Path moduleDirectory : moduleDirectories) {
            if (selected.size() >= MAX_MODULES
                    && !Files.isRegularFile(moduleDirectory.resolve(
                            MODULE_MANIFEST_NAME), LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            try {
                ModulePlan candidate = verifyModuleDirectory(
                        moduleDirectory, coreManifest, game);
                if (conflicted.contains(candidate.moduleId)) {
                    continue;
                }
                ModulePlan current = selected.get(candidate.moduleId);
                if (current == null) {
                    if (selected.size() < MAX_MODULES) {
                        selected.put(candidate.moduleId, candidate);
                    }
                    continue;
                }
                int version = compareVersions(candidate.moduleVersion,
                        current.moduleVersion);
                if (version > 0) {
                    selected.put(candidate.moduleId, candidate);
                } else if (version == 0
                        && !candidate.moduleJarSha256.equals(
                                current.moduleJarSha256)) {
                    selected.remove(candidate.moduleId);
                    conflicted.add(candidate.moduleId);
                    event("bootstrap_module_skipped",
                            "module", candidate.moduleId,
                            "reason", "same_version_hash_conflict");
                }
            } catch (BootstrapFailure failure) {
                event("bootstrap_module_skipped",
                        "reason", failure.code);
            } catch (Throwable throwable) {
                event("bootstrap_module_skipped",
                        "reason", "module_internal_error");
            }
        }
        ArrayList<ModulePlan> result = new ArrayList<>(selected.values());
        result.sort((left, right) -> left.moduleId.compareTo(right.moduleId));
        return isolateDuplicateModuleClasses(result);
    }

    private static void collectModuleDirectories(Path root,
            Set<Path> result) {
        try {
            requireSafeDirectory(root, "module_search_root_unsafe");
            collectModuleDirectoryCandidate(root, result);
            for (Path child : listSafeDirectories(root,
                    MAX_DISCOVERY_DIRECTORIES)) {
                if (result.size() >= MAX_DISCOVERY_DIRECTORIES) {
                    return;
                }
                collectModuleDirectoryCandidate(child, result);
                collectModsContainer(child.resolve("Contents").resolve("mods"),
                        result);
                collectModsContainer(child.resolve("mods"), result);
            }
        } catch (Throwable throwable) {
            event("bootstrap_module_root_skipped",
                    "reason", throwable instanceof BootstrapFailure failure
                            ? failure.code : "module_root_internal_error");
        }
    }

    private static void collectModsContainer(Path container,
            Set<Path> result) throws Exception {
        if (!Files.isDirectory(container, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        requireSafeDirectory(container, "module_container_unsafe");
        for (Path modRoot : listSafeDirectories(container,
                MAX_DISCOVERY_DIRECTORIES)) {
            if (result.size() >= MAX_DISCOVERY_DIRECTORIES) {
                return;
            }
            collectModuleDirectoryCandidate(modRoot, result);
        }
    }

    private static void collectModuleDirectoryCandidate(Path modRoot,
            Set<Path> result) {
        Path candidate = modRoot.resolve("42").resolve("media")
                .resolve("java").resolve("smb-runtime-module")
                .toAbsolutePath().normalize();
        if (Files.isDirectory(candidate, LinkOption.NOFOLLOW_LINKS)) {
            result.add(candidate);
        }
    }

    private static List<Path> listSafeDirectories(Path root, int limit)
            throws Exception {
        ArrayList<Path> result = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(root)) {
            for (Path child : stream) {
                if (result.size() >= limit) {
                    break;
                }
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(child)) {
                    result.add(child.toAbsolutePath().normalize());
                }
            }
        }
        result.sort(Path::compareTo);
        return result;
    }

    private static ModulePlan verifyModuleDirectory(Path root,
            CoreManifest coreManifest, GameSelection game) throws Exception {
        requireSafeDirectory(root, "module_root_unsafe");
        Path manifestPath = root.resolve(MODULE_MANIFEST_NAME).normalize();
        Path signaturePath = root.resolve(MODULE_SIGNATURE_NAME).normalize();
        Path manifestV2Path = root.resolve(
                MODULE_MANIFEST_V2_NAME).normalize();
        Path signatureV2Path = root.resolve(
                MODULE_SIGNATURE_V2_NAME).normalize();
        Path manifestV3Path = root.resolve(
                MODULE_MANIFEST_V3_NAME).normalize();
        Path signatureV3Path = root.resolve(
                MODULE_SIGNATURE_V3_NAME).normalize();
        Path moduleJar = root.resolve(MODULE_JAR_NAME).normalize();
        requireChild(root, manifestPath, "module_manifest_path_unsafe");
        requireChild(root, signaturePath, "module_signature_path_unsafe");
        requireChild(root, manifestV2Path,
                "module_manifest_v2_path_unsafe");
        requireChild(root, signatureV2Path,
                "module_signature_v2_path_unsafe");
        requireChild(root, manifestV3Path,
                "module_manifest_v3_path_unsafe");
        requireChild(root, signatureV3Path,
                "module_signature_v3_path_unsafe");
        Path manifestV4Path = root.resolve(
                MODULE_MANIFEST_V4_NAME).normalize();
        Path signatureV4Path = root.resolve(
                MODULE_SIGNATURE_V4_NAME).normalize();
        requireChild(root, manifestV4Path,
                "module_manifest_v4_path_unsafe");
        requireChild(root, signatureV4Path,
                "module_signature_v4_path_unsafe");
        requireChild(root, moduleJar, "module_jar_path_unsafe");
        requireSafeRegularFile(manifestPath,
                "module_manifest_missing_or_unsafe");
        requireSafeRegularFile(signaturePath,
                "module_signature_missing_or_unsafe");
        requireSafeRegularFile(moduleJar, "module_jar_missing_or_unsafe");

        ModuleManifest primary = verifyModuleManifest(
                manifestPath, signaturePath, "module");
        boolean hasManifestV2 = Files.exists(
                manifestV2Path, LinkOption.NOFOLLOW_LINKS);
        boolean hasSignatureV2 = Files.exists(
                signatureV2Path, LinkOption.NOFOLLOW_LINKS);
        require(hasManifestV2 == hasSignatureV2,
                "module_manifest_v2_incomplete");
        boolean hasManifestV3 = Files.exists(
                manifestV3Path, LinkOption.NOFOLLOW_LINKS);
        boolean hasSignatureV3 = Files.exists(
                signatureV3Path, LinkOption.NOFOLLOW_LINKS);
        require(hasManifestV3 == hasSignatureV3,
                "module_manifest_v3_incomplete");
        require(!(hasManifestV2 && hasManifestV3),
                "module_manifest_sidecar_conflict");
        boolean hasManifestV4 = Files.exists(
                manifestV4Path, LinkOption.NOFOLLOW_LINKS);
        boolean hasSignatureV4 = Files.exists(
                signatureV4Path, LinkOption.NOFOLLOW_LINKS);
        require(hasManifestV4 == hasSignatureV4,
                "module_manifest_v4_incomplete");
        require(!(hasManifestV2 && hasManifestV4),
                "module_manifest_sidecar_conflict");
        ModuleManifest manifest = primary;
        if (hasManifestV4) {
            // Bootstraps older than 0.7.0 never read this sidecar; they keep
            // the v2 primary or the v3 profile list. Here the module is bound
            // to the exact bytes of each game class it transforms, so a
            // hotfix that leaves those classes untouched keeps the module.
            requireSafeRegularFile(manifestV4Path,
                    "module_manifest_v4_missing_or_unsafe");
            requireSafeRegularFile(signatureV4Path,
                    "module_signature_v4_missing_or_unsafe");
            ModuleManifest sidecar = verifyModuleManifest(
                    manifestV4Path, signatureV4Path, "module_v4");
            require(!primary.legacyManifest && !primary.profileManifest
                            && !primary.classManifest
                            && primary.moduleProtocol
                            == MODULE_PROTOCOL_CURRENT,
                    "module_v4_primary_invalid");
            require(sidecar.classManifest, "module_v4_sidecar_invalid");
            require(primary.keyId.equals(sidecar.keyId)
                            && primary.moduleId.equals(sidecar.moduleId)
                            && primary.modId.equals(sidecar.modId)
                            && primary.moduleVersion.equals(
                            sidecar.moduleVersion)
                            && primary.moduleJarSha256.equals(
                            sidecar.moduleJarSha256)
                            && primary.entrypoint.equals(sidecar.entrypoint)
                            && primary.compatibilityMode.equals(
                            sidecar.compatibilityMode)
                            && Set.copyOf(primary.modes).equals(
                            Set.copyOf(sidecar.modes))
                            && Set.copyOf(primary.capabilities).equals(
                            Set.copyOf(sidecar.capabilities))
                            && Set.copyOf(primary.targets).equals(
                            Set.copyOf(sidecar.targets)),
                    "module_v4_identity_mismatch");
            sidecar.validateCompatibility(coreManifest, game);
            manifest = sidecar;
        } else if (hasManifestV2) {
            requireSafeRegularFile(manifestV2Path,
                    "module_manifest_v2_missing_or_unsafe");
            requireSafeRegularFile(signatureV2Path,
                    "module_signature_v2_missing_or_unsafe");
            ModuleManifest sidecar = verifyModuleManifest(
                    manifestV2Path, signatureV2Path, "module_v2");
            require(primary.legacyManifest
                            && primary.moduleProtocol
                            == MODULE_PROTOCOL_LEGACY,
                    "module_twin_primary_invalid");
            require(!sidecar.legacyManifest
                            && sidecar.moduleProtocol
                            == MODULE_PROTOCOL_CURRENT,
                    "module_twin_sidecar_invalid");
            require(primary.keyId.equals(sidecar.keyId)
                            && primary.moduleId.equals(sidecar.moduleId)
                            && primary.modId.equals(sidecar.modId)
                            && primary.moduleVersion.equals(
                            sidecar.moduleVersion)
                            && primary.moduleJarSha256.equals(
                            sidecar.moduleJarSha256),
                    "module_twin_identity_mismatch");
            sidecar.validateCompatibility(coreManifest, game);
            manifest = sidecar;
        } else if (hasManifestV3) {
            // Bootstraps older than 0.6.0 read only the v2 primary, which
            // stays pinned to one build. This sidecar lists every certified
            // profile the same signed module supports.
            requireSafeRegularFile(manifestV3Path,
                    "module_manifest_v3_missing_or_unsafe");
            requireSafeRegularFile(signatureV3Path,
                    "module_signature_v3_missing_or_unsafe");
            ModuleManifest sidecar = verifyModuleManifest(
                    manifestV3Path, signatureV3Path, "module_v3");
            require(!primary.legacyManifest && !primary.profileManifest
                            && primary.moduleProtocol
                            == MODULE_PROTOCOL_CURRENT,
                    "module_v3_primary_invalid");
            require(sidecar.profileManifest, "module_v3_sidecar_invalid");
            require(primary.keyId.equals(sidecar.keyId)
                            && primary.moduleId.equals(sidecar.moduleId)
                            && primary.modId.equals(sidecar.modId)
                            && primary.moduleVersion.equals(
                            sidecar.moduleVersion)
                            && primary.moduleJarSha256.equals(
                            sidecar.moduleJarSha256)
                            && primary.entrypoint.equals(sidecar.entrypoint)
                            && primary.compatibilityMode.equals(
                            sidecar.compatibilityMode),
                    "module_v3_identity_mismatch");
            sidecar.validateCompatibility(coreManifest, game);
            manifest = sidecar;
        } else {
            primary.validateCompatibility(coreManifest, game);
        }
        require(manifest.moduleJarSha256.equals(sha256(moduleJar)),
                "module_jar_hash_mismatch");
        Set<String> classEntries = verifyModuleJarBoundary(moduleJar,
                manifest.entrypoint);
        if (hasManifestV2) {
            require(classEntries.contains(
                            primary.entrypoint.replace('.', '/') + ".class"),
                    "module_twin_primary_entrypoint_missing");
        }
        return new ModulePlan(moduleJar, manifest.moduleId, manifest.modId,
                manifest.moduleVersion, manifest.moduleProtocol,
                manifest.entrypoint, manifest.compatibilityMode,
                manifest.moduleJarSha256, manifest.modes,
                manifest.capabilities, manifest.targets, classEntries);
    }

    private static ModuleManifest verifyModuleManifest(
            Path manifestPath, Path signaturePath, String signatureLabel)
            throws Exception {
        byte[] manifestBytes = readLimited(manifestPath, MAX_JSON_BYTES,
                "module_manifest_too_large");
        byte[] signatureBytes = decodeSignature(readLimited(signaturePath,
                MAX_SIGNATURE_BYTES, "module_signature_too_large"),
                signatureLabel);
        verifySignature(manifestBytes, signatureBytes, signatureLabel);
        return ModuleManifest.parse(parseObject(
                manifestBytes, "module_manifest_invalid"));
    }

    static Set<String> verifyModuleJarBoundary(Path moduleJar,
            String entrypoint) throws Exception {
        require(Files.size(moduleJar) <= MAX_MODULE_JAR_BYTES,
                "module_jar_file_too_large");
        LinkedHashSet<String> classEntries = new LinkedHashSet<>();
        HashSet<String> entryNames = new HashSet<>();
        long expandedBytes = 0L;
        int entryCount = 0;
        try (JarFile jar = new JarFile(moduleJar.toFile(), true)) {
            require(jar.getManifest() != null,
                    "module_jar_manifest_missing");
            Attributes attributes = jar.getManifest().getMainAttributes();
            require(attributes.getValue(Attributes.Name.CLASS_PATH) == null,
                    "module_jar_class_path_forbidden");
            require(attributes.getValue("Multi-Release") == null,
                    "module_jar_multi_release_forbidden");
            require(attributes.getValue(Attributes.Name.MAIN_CLASS) == null
                            && attributes.getValue("Premain-Class") == null
                            && attributes.getValue("Agent-Class") == null
                            && attributes.getValue("Launcher-Agent-Class") == null
                            && attributes.getValue("Boot-Class-Path") == null,
                    "module_jar_executable_manifest_forbidden");
            require("true".equals(attributes.getValue("SMB-Runtime-Module")),
                    "module_jar_identity_invalid");
            require("com.simbaproduz".equals(
                            attributes.getValue("Implementation-Vendor-Id")),
                    "module_jar_vendor_invalid");

            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                entryCount++;
                require(entryCount <= MAX_MODULE_JAR_ENTRIES,
                        "module_jar_entry_limit_exceeded");
                String name = entry.getName();
                validateModuleEntryName(name);
                require(entryNames.add(name),
                        "module_jar_duplicate_entry");
                String lower = name.toLowerCase(Locale.ROOT);
                require(!lower.startsWith("meta-inf/versions/"),
                        "module_jar_version_overlay_forbidden");
                require(!lower.startsWith("meta-inf/services/"),
                        "module_jar_service_provider_forbidden");
                require(!lower.equals("module-info.class")
                                && !lower.endsWith("/module-info.class"),
                        "module_jar_module_descriptor_forbidden");
                if (entry.isDirectory()) {
                    continue;
                }

                long declaredSize = entry.getSize();
                require(declaredSize < 0L
                                || declaredSize <= MAX_MODULE_ENTRY_BYTES,
                        "module_jar_entry_too_large");
                byte[] prefix = new byte[8];
                int prefixLength = 0;
                long entryBytes = 0L;
                try (var input = jar.getInputStream(entry)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) >= 0) {
                        if (read == 0) {
                            continue;
                        }
                        if (prefixLength < prefix.length) {
                            int copied = Math.min(read,
                                    prefix.length - prefixLength);
                            System.arraycopy(buffer, 0, prefix, prefixLength,
                                    copied);
                            prefixLength += copied;
                        }
                        entryBytes += read;
                        expandedBytes += read;
                        require(entryBytes <= MAX_MODULE_ENTRY_BYTES,
                                "module_jar_entry_too_large");
                        require(expandedBytes <= MAX_MODULE_EXPANDED_BYTES,
                                "module_jar_expanded_limit_exceeded");
                    }
                }
                require(declaredSize < 0L || declaredSize == entryBytes,
                        "module_jar_entry_size_mismatch");

                if (lower.endsWith(".class")) {
                    require(name.startsWith(FIRST_PARTY_CLASS_PREFIX),
                            "module_jar_foreign_class_forbidden");
                    for (String prefixValue : FORBIDDEN_CLASS_PREFIXES) {
                        require(!lower.startsWith(prefixValue),
                                "module_jar_protected_class_forbidden");
                    }
                    require(prefixLength >= 4
                                    && (prefix[0] & 0xff) == 0xca
                                    && (prefix[1] & 0xff) == 0xfe
                                    && (prefix[2] & 0xff) == 0xba
                                    && (prefix[3] & 0xff) == 0xbe,
                            "module_jar_class_header_invalid");
                    require(classEntries.add(name),
                            "module_jar_duplicate_class");
                } else {
                    validateModuleResource(name, lower, prefix,
                            prefixLength);
                }
            }
        }
        String entrypointClass = entrypoint.replace('.', '/') + ".class";
        require(classEntries.contains(entrypointClass),
                "module_entrypoint_missing");
        require(!classEntries.isEmpty(), "module_jar_classes_missing");
        return Set.copyOf(classEntries);
    }

    private static void validateModuleEntryName(String name)
            throws BootstrapFailure {
        require(name != null && !name.isEmpty()
                        && name.length() <= MAX_MODULE_ENTRY_NAME_CHARS,
                "module_jar_entry_name_invalid");
        require(name.indexOf('\0') < 0 && name.indexOf('\\') < 0
                        && !name.startsWith("/") && !name.startsWith("./"),
                "module_jar_entry_name_invalid");
        String trimmed = name.endsWith("/")
                ? name.substring(0, name.length() - 1) : name;
        require(!trimmed.isEmpty(), "module_jar_entry_name_invalid");
        for (String segment : trimmed.split("/", -1)) {
            require(!segment.isEmpty() && !segment.equals(".")
                            && !segment.equals(".."),
                    "module_jar_entry_name_invalid");
        }
    }

    private static void validateModuleResource(String name, String lower,
            byte[] prefix, int prefixLength) throws BootstrapFailure {
        boolean legalMetadata = lower.equals("meta-inf/manifest.mf")
                || lower.matches("meta-inf/(?:license|notice|third-party-notices)"
                        + "(?:[._-][a-z0-9._-]+)?");
        require(name.startsWith(FIRST_PARTY_CLASS_PREFIX) || legalMetadata,
                "module_jar_resource_namespace_forbidden");
        String extension = lower.substring(lower.lastIndexOf('.') >= 0
                ? lower.lastIndexOf('.') : lower.length());
        require(!EXECUTABLE_RESOURCE_EXTENSIONS.contains(extension)
                        && !lower.matches(".*\\.so(?:\\.[0-9]+)*$"),
                "module_jar_executable_payload_forbidden");
        require(!hasExecutableMagic(prefix, prefixLength),
                "module_jar_executable_payload_forbidden");
    }

    private static boolean hasExecutableMagic(byte[] prefix, int length) {
        if (length >= 2 && prefix[0] == 'M' && prefix[1] == 'Z') {
            return true;
        }
        if (length >= 2 && prefix[0] == '#' && prefix[1] == '!') {
            return true;
        }
        if (length >= 4) {
            int value = ((prefix[0] & 0xff) << 24)
                    | ((prefix[1] & 0xff) << 16)
                    | ((prefix[2] & 0xff) << 8)
                    | (prefix[3] & 0xff);
            if (value == 0x7f454c46 || value == 0xfeedface
                    || value == 0xcefaedfe || value == 0xfeedfacf
                    || value == 0xcffaedfe || value == 0xcafebabe
                    || value == 0x504b0304 || value == 0x504b0506
                    || value == 0x504b0708 || value == 0x0061736d) {
                return true;
            }
        }
        return length >= 4 && prefix[0] == 'd' && prefix[1] == 'e'
                && prefix[2] == 'x' && prefix[3] == '\n';
    }

    static List<ModulePlan> isolateDuplicateModuleClasses(
            List<ModulePlan> modules) {
        LinkedHashMap<String, String> owners = new LinkedHashMap<>();
        LinkedHashSet<String> conflicted = new LinkedHashSet<>();
        for (ModulePlan module : modules) {
            for (String classEntry : module.classEntries) {
                String owner = owners.putIfAbsent(classEntry, module.moduleId);
                if (owner != null && !owner.equals(module.moduleId)) {
                    conflicted.add(owner);
                    conflicted.add(module.moduleId);
                }
            }
        }
        if (conflicted.isEmpty()) {
            return List.copyOf(modules);
        }
        ArrayList<ModulePlan> accepted = new ArrayList<>();
        for (ModulePlan module : modules) {
            if (conflicted.contains(module.moduleId)) {
                event("bootstrap_module_skipped", "module", module.moduleId,
                        "reason", "duplicate_class_conflict");
            } else {
                accepted.add(module);
            }
        }
        return List.copyOf(accepted);
    }

    static List<ModulePlan> verifyModuleEntrypointSources(
            List<ModulePlan> modules, ClassLoader loader) {
        ArrayList<ModulePlan> accepted = new ArrayList<>();
        for (ModulePlan module : modules) {
            try {
                if (!sha256(module.moduleJar).equals(
                        module.moduleJarSha256)) {
                    event("bootstrap_module_skipped",
                            "module", module.moduleId,
                            "reason", "module_jar_rehash_mismatch");
                    continue;
                }
                Class<?> entrypoint = Class.forName(
                        module.entrypoint, false, loader);
                var protectionDomain = entrypoint.getProtectionDomain();
                var codeSource = protectionDomain == null
                        ? null : protectionDomain.getCodeSource();
                URI location = codeSource == null
                        ? null : codeSource.getLocation().toURI();
                Path observed = location == null
                        ? null : Path.of(location).toRealPath();
                Path expected = module.moduleJar.toRealPath();
                if (observed == null || !observed.equals(expected)) {
                    event("bootstrap_module_skipped",
                            "module", module.moduleId,
                            "reason", "entrypoint_code_source_mismatch");
                    continue;
                }
                accepted.add(module);
            } catch (Exception | LinkageError exception) {
                event("bootstrap_module_skipped",
                        "module", module.moduleId,
                        "reason", "entrypoint_code_source_unavailable");
            }
        }
        return List.copyOf(accepted);
    }

    private static void verifyAndAdvanceState(Path bootstrapRoot,
            CoreManifest manifest) throws Exception {
        Path state = bootstrapRoot.resolve(ACCEPTED_STATE_NAME).normalize();
        requireChild(bootstrapRoot, state, "accepted_state_path_unsafe");
        if (Files.exists(state, LinkOption.NOFOLLOW_LINKS)) {
            requireSafeRegularFile(state, "accepted_state_unsafe");
            List<String> lines = Files.readAllLines(state, StandardCharsets.US_ASCII);
            require(lines.size() == 2, "accepted_state_invalid");
            long sequence;
            try {
                sequence = Long.parseLong(lines.get(0));
            } catch (NumberFormatException exception) {
                throw new BootstrapFailure("accepted_state_invalid");
            }
            String hash = normalizeHash(lines.get(1), "accepted_state_invalid");
            require(manifest.releaseSequence >= sequence,
                    "core_release_downgrade_rejected");
            if (manifest.releaseSequence == sequence) {
                require(manifest.coreJarSha256.equals(hash),
                        "core_release_sequence_conflict");
                return;
            }
        }
        String text = manifest.releaseSequence + "\n" + manifest.coreJarSha256 + "\n";
        Path temporary = bootstrapRoot.resolve(ACCEPTED_STATE_NAME + ".tmp."
                + ProcessHandle.current().pid()).normalize();
        requireChild(bootstrapRoot, temporary, "accepted_state_temp_path_unsafe");
        try {
            Files.writeString(temporary, text, StandardCharsets.US_ASCII,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            try {
                Files.move(temporary, state, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                throw new BootstrapFailure("accepted_state_atomic_move_unsupported");
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /**
     * Hands the selected game profile to the core before it starts. A core
     * older than 0.6.0 has no handoff and admits only the build it was made
     * for, so it may run only on a certified profile.
     */
    static void handOffGameProfile(Class<?> entrypoint, GameSelection game)
            throws Exception {
        Method handoff;
        try {
            handoff = entrypoint.getMethod("configureGameProfile",
                    String.class, String.class, String.class);
        } catch (NoSuchMethodException exception) {
            require(GAME_PROFILE_CERTIFIED.equals(game.status),
                    "core_game_profile_handoff_unsupported");
            return;
        }
        require(Modifier.isPublic(handoff.getModifiers())
                        && Modifier.isStatic(handoff.getModifiers())
                        && handoff.getReturnType() == void.class,
                "core_game_profile_contract_invalid");
        try {
            handoff.invoke(null, game.status, game.gameBuild,
                    game.gameJarSha256);
        } catch (InvocationTargetException exception) {
            throw new BootstrapFailure("core_game_profile_handoff_failed");
        }
    }

    /**
     * Admission for the application class-loader route, where the core's
     * javaagent startup does not run. Returns quietly for a core older than
     * 0.6.0, which the handoff already limited to certified profiles.
     */
    static void admitGameProfile(Class<?> entrypoint, GameSelection game)
            throws Exception {
        Method admit;
        try {
            admit = entrypoint.getMethod("admitGameProfile", Path.class);
        } catch (NoSuchMethodException exception) {
            return;
        }
        require(Modifier.isPublic(admit.getModifiers())
                        && Modifier.isStatic(admit.getModifiers())
                        && admit.getReturnType() == String.class,
                "core_game_profile_contract_invalid");
        Object rejection;
        try {
            rejection = admit.invoke(null, game.gameJar);
        } catch (InvocationTargetException exception) {
            throw new BootstrapFailure("core_game_profile_admission_failed");
        }
        require(rejection == null, "core_game_profile_rejected");
    }

    private static void loadCore(Instrumentation instrumentation, Path coreJar,
            CoreManifest manifest, GameSelection game, List<ModulePlan> modules)
            throws Exception {
        JarFile attached = new JarFile(coreJar.toFile(), true);
        boolean retained = false;
        try {
            instrumentation.appendToSystemClassLoaderSearch(attached);
            ATTACHED_JARS.add(attached);
            retained = true;
            ArrayList<ModulePlan> attachedModules = new ArrayList<>();
            for (ModulePlan module : modules) {
                JarFile moduleJar = null;
                boolean moduleRetained = false;
                try {
                    moduleJar = new JarFile(module.moduleJar.toFile(), true);
                    instrumentation.appendToSystemClassLoaderSearch(moduleJar);
                    ATTACHED_JARS.add(moduleJar);
                    moduleRetained = true;
                    attachedModules.add(module);
                } catch (Throwable throwable) {
                    event("bootstrap_module_skipped",
                            "module", module.moduleId,
                            "reason", "module_attach_failed");
                } finally {
                    if (!moduleRetained && moduleJar != null) {
                        moduleJar.close();
                    }
                }
            }
            Class<?> entrypoint = Class.forName(CORE_ENTRYPOINT, true,
                    ClassLoader.getSystemClassLoader());
            List<ModulePlan> verifiedModules =
                    verifyModuleEntrypointSources(attachedModules,
                            ClassLoader.getSystemClassLoader());
            handOffGameProfile(entrypoint, game);
            Method configure = entrypoint.getMethod("configureModules",
                    String[].class);
            require(Modifier.isPublic(configure.getModifiers())
                            && Modifier.isStatic(configure.getModifiers())
                            && configure.getReturnType() == void.class,
                    "core_module_configuration_contract_invalid");
            try {
                configure.invoke(null, (Object) encodedModules(
                        verifiedModules));
            } catch (InvocationTargetException exception) {
                throw new BootstrapFailure(
                        "core_module_configuration_failed");
            }
            Method bootstrap = entrypoint.getMethod("bootstrap", String.class,
                    Instrumentation.class);
            require(Modifier.isPublic(bootstrap.getModifiers())
                            && Modifier.isStatic(bootstrap.getModifiers())
                            && bootstrap.getReturnType() == void.class,
                    "core_entrypoint_contract_invalid");
            String mode = System.getProperty("smb.runtime.mode", "auto").trim();
            try {
                bootstrap.invoke(null, mode, instrumentation);
            } catch (InvocationTargetException exception) {
                throw new BootstrapFailure("core_entrypoint_failed");
            }
        } finally {
            if (!retained) {
                attached.close();
            }
        }
    }

    private static String[] encodedModules(List<ModulePlan> modules) {
        String[] result = new String[modules.size()];
        for (int index = 0; index < modules.size(); index++) {
            result[index] = modules.get(index).encode();
        }
        return result;
    }

    private static byte[] readLimited(Path path, int limit, String code)
            throws IOException, BootstrapFailure {
        long size = Files.size(path);
        require(size >= 1 && size <= limit, code);
        byte[] bytes = Files.readAllBytes(path);
        require(bytes.length >= 1 && bytes.length <= limit, code);
        return bytes;
    }

    private static Map<String, Object> parseObject(byte[] bytes, String code)
            throws BootstrapFailure {
        String text = decodeUtf8(bytes, code);
        try {
            Object parsed = new JsonParser(text).parse();
            if (!(parsed instanceof Map<?, ?> raw)) {
                throw new IllegalArgumentException("root");
            }
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("key");
                }
                result.put(key, entry.getValue());
            }
            return result;
        } catch (RuntimeException exception) {
            throw new BootstrapFailure(code);
        }
    }

    private static String decodeUtf8(byte[] bytes, String code)
            throws BootstrapFailure {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException exception) {
            throw new BootstrapFailure(code);
        }
    }

    private static String sha256(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                }
            }
        }
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest.digest()) {
            result.append(String.format(Locale.ROOT, "%02X", value & 0xff));
        }
        return result.toString();
    }

    private static String sha256(byte[] bytes) throws Exception {
        StringBuilder result = new StringBuilder(64);
        for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            result.append(String.format(Locale.ROOT, "%02X", value & 0xff));
        }
        return result.toString();
    }

    private static void requireSafeDirectory(Path path, String code)
            throws IOException, BootstrapFailure {
        requireSafePathChain(path, code);
        BasicFileAttributes attributes = Files.readAttributes(path,
                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        require(attributes.isDirectory(), code);
    }

    private static void requireSafeRegularFile(Path path, String code)
            throws IOException, BootstrapFailure {
        requireSafePathChain(path, code);
        BasicFileAttributes attributes = Files.readAttributes(path,
                BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        require(attributes.isRegularFile(), code);
    }

    private static void requireSafePathChain(Path path, String code)
            throws IOException, BootstrapFailure {
        Path absolute = path.toAbsolutePath().normalize();
        require(Files.exists(absolute, LinkOption.NOFOLLOW_LINKS), code);
        Path current = absolute.getRoot();
        require(current != null, code);
        for (Path part : absolute) {
            current = current.resolve(part);
            BasicFileAttributes attributes = Files.readAttributes(current,
                    BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            require(!attributes.isSymbolicLink() && !attributes.isOther(), code);
            require(!Files.isSymbolicLink(current), code);
            try {
                Object reparse = Files.getAttribute(current, "dos:reparsePoint",
                        LinkOption.NOFOLLOW_LINKS);
                require(!Boolean.TRUE.equals(reparse), code);
            } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
                // The basic no-follow checks above remain the portable boundary.
            }
        }
    }

    private static void requireChild(Path root, Path child, String code)
            throws BootstrapFailure {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedChild = child.toAbsolutePath().normalize();
        require(!normalizedChild.equals(normalizedRoot)
                && normalizedChild.startsWith(normalizedRoot), code);
    }

    private static void requireExactKeys(Map<String, Object> object,
            Set<String> expected, String code) throws BootstrapFailure {
        require(object.keySet().equals(expected), code);
    }

    private static String string(Map<String, Object> object, String key)
            throws BootstrapFailure {
        Object value = object.get(key);
        require(value instanceof String, "core_manifest_field_type_invalid");
        return (String) value;
    }

    private static long integer(Map<String, Object> object, String key)
            throws BootstrapFailure {
        Object value = object.get(key);
        require(value instanceof Long, "core_manifest_field_type_invalid");
        return (Long) value;
    }

    private static String normalizeHash(String value, String code)
            throws BootstrapFailure {
        String normalized = value.toUpperCase(Locale.ROOT);
        require(HASH_PATTERN.matcher(normalized).matches(), code);
        return normalized;
    }

    private static void require(boolean condition, String code)
            throws BootstrapFailure {
        if (!condition) {
            throw new BootstrapFailure(code);
        }
    }

    private static void event(String code, String... fields) {
        StringBuilder output = new StringBuilder("[SMB Runtime Bootstrap] event=")
                .append(code).append(" version=").append(VERSION);
        for (int index = 0; index + 1 < fields.length; index += 2) {
            output.append(' ').append(fields[index]).append('=')
                    .append(fields[index + 1]);
        }
        System.out.println(output);
    }

    private static void failure(String code) {
        System.err.println("[SMB Runtime Bootstrap] event=bootstrap_core_disabled"
                + " code=" + code + " version=" + VERSION);
    }

    private static int compareVersions(String left, String right) {
        String[] leftParts = left.split("\\.");
        String[] rightParts = right.split("\\.");
        for (int index = 0; index < 3; index++) {
            int comparison = Integer.compare(
                    Integer.parseInt(leftParts[index]),
                    Integer.parseInt(rightParts[index]));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    private static final class BootstrapConfig {
        private final Path coreRoot;
        private final List<Path> moduleSearchRoots;

        private BootstrapConfig(Path coreRoot,
                List<Path> moduleSearchRoots) {
            this.coreRoot = coreRoot;
            this.moduleSearchRoots = moduleSearchRoots;
        }

        static BootstrapConfig parse(Map<String, Object> object)
                throws Exception {
            requireExactKeys(object,
                    Set.of("schema", "coreRoot", "moduleSearchRoots"),
                    "config_fields_invalid");
            require(CONFIG_SCHEMA.equals(string(object, "schema")),
                    "config_schema_invalid");
            Path coreRoot = Path.of(string(object, "coreRoot"));
            require(coreRoot.isAbsolute(), "core_root_not_absolute");
            coreRoot = coreRoot.normalize();
            requireSafeDirectory(coreRoot,
                    "core_root_missing_or_unsafe");

            Object rawRoots = object.get("moduleSearchRoots");
            require(rawRoots instanceof List<?>,
                    "module_search_roots_type_invalid");
            List<?> rawList = (List<?>) rawRoots;
            require(rawList.size() <= MAX_MODULE_ROOTS,
                    "module_search_roots_invalid");
            LinkedHashSet<Path> roots = new LinkedHashSet<>();
            for (Object raw : rawList) {
                require(raw instanceof String,
                        "module_search_root_invalid");
                Path root = Path.of((String) raw);
                require(root.isAbsolute(),
                        "module_search_root_not_absolute");
                root = root.normalize();
                requireSafeDirectory(root,
                        "module_search_root_missing_or_unsafe");
                require(roots.add(root),
                        "module_search_root_duplicate");
            }
            return new BootstrapConfig(coreRoot, List.copyOf(roots));
        }
    }

    static final class ClassLoaderPlan {
        final Path coreJar;
        final Path gameJar;
        final GameSelection game;
        final String coreVersion;
        final List<ModulePlan> modules;

        private ClassLoaderPlan(Path coreJar, GameSelection game,
                String coreVersion, List<ModulePlan> modules) {
            this.coreJar = coreJar;
            this.gameJar = game.gameJar;
            this.game = game;
            this.coreVersion = coreVersion;
            this.modules = modules;
        }
    }

    static final class ModulePlan {
        final Path moduleJar;
        final String moduleId;
        final String modId;
        final String moduleVersion;
        final long moduleProtocol;
        final String entrypoint;
        final String compatibilityMode;
        final String moduleJarSha256;
        final List<String> modes;
        final List<String> capabilities;
        final List<String> targets;
        final Set<String> classEntries;

        ModulePlan(Path moduleJar, String moduleId, String modId,
                String moduleVersion, long moduleProtocol,
                String entrypoint, String compatibilityMode,
                String moduleJarSha256, List<String> modes,
                List<String> capabilities, List<String> targets) {
            this(moduleJar, moduleId, modId, moduleVersion, moduleProtocol,
                    entrypoint, compatibilityMode, moduleJarSha256, modes,
                    capabilities, targets,
                    Set.of(entrypoint.replace('.', '/') + ".class"));
        }

        ModulePlan(Path moduleJar, String moduleId, String modId,
                String moduleVersion, long moduleProtocol,
                String entrypoint, String compatibilityMode,
                String moduleJarSha256, List<String> modes,
                List<String> capabilities, List<String> targets,
                Set<String> classEntries) {
            this.moduleJar = moduleJar;
            this.moduleId = moduleId;
            this.modId = modId;
            this.moduleVersion = moduleVersion;
            this.moduleProtocol = moduleProtocol;
            this.entrypoint = entrypoint;
            this.compatibilityMode = compatibilityMode;
            this.moduleJarSha256 = moduleJarSha256;
            this.modes = List.copyOf(modes);
            this.capabilities = List.copyOf(capabilities);
            this.targets = List.copyOf(targets);
            this.classEntries = Set.copyOf(classEntries);
        }

        String encode() {
            if (moduleProtocol == MODULE_PROTOCOL_CURRENT) {
                return String.join("\t",
                        "v2", moduleId, modId, moduleVersion,
                        Long.toString(moduleProtocol), entrypoint,
                        compatibilityMode, String.join(",", modes),
                        String.join(",", capabilities),
                        String.join(",", targets));
            }
            return "v1\t" + moduleId + "\t" + moduleVersion + "\t"
                    + entrypoint + "\t" + String.join(",", targets);
        }
    }

    private static final class ModuleManifest {
        private static final Set<String> V1_KEYS = Set.of(
                "schema", "productId", "keyId", "moduleId", "modId",
                "moduleVersion", "moduleProtocol", "runtimeProtocolMin",
                "runtimeProtocolMax", "gameBuild", "gameJarSha256",
                "moduleJarSha256", "entrypoint", "modes", "capabilities",
                "targets");
        private static final Set<String> V2_TRANSFORM_KEYS = Set.of(
                "schema", "productId", "keyId", "moduleId", "modId",
                "moduleVersion", "moduleProtocol", "runtimeProtocolMin",
                "runtimeProtocolMax", "compatibilityMode",
                "requiredCapabilities", "gameBuild", "gameJarSha256",
                "moduleJarSha256", "entrypoint", "modes", "capabilities",
                "targets");
        private static final Set<String> V2_RUNTIME_ABI_KEYS = Set.of(
                "schema", "productId", "keyId", "moduleId", "modId",
                "moduleVersion", "moduleProtocol", "runtimeProtocolMin",
                "runtimeProtocolMax", "compatibilityMode",
                "requiredCapabilities", "moduleJarSha256", "entrypoint",
                "modes", "capabilities", "targets");
        private static final Set<String> V3_TRANSFORM_KEYS = Set.of(
                "schema", "productId", "keyId", "moduleId", "modId",
                "moduleVersion", "moduleProtocol", "runtimeProtocolMin",
                "runtimeProtocolMax", "compatibilityMode",
                "requiredCapabilities", "gameProfiles",
                "moduleJarSha256", "entrypoint", "modes", "capabilities",
                "targets");
        private static final Set<String> V4_TRANSFORM_KEYS = Set.of(
                "schema", "productId", "keyId", "moduleId", "modId",
                "moduleVersion", "moduleProtocol", "runtimeProtocolMin",
                "runtimeProtocolMax", "compatibilityMode",
                "requiredCapabilities", "targetClasses",
                "moduleJarSha256", "entrypoint", "modes", "capabilities",
                "targets");
        private static final Set<String> TARGET_CLASS_KEYS =
                Set.of("class", "sha256");

        private boolean classManifest;
        private Map<String, Set<String>> targetClasses = Map.of();
        private final String keyId;
        private final String moduleId;
        private final String modId;
        private final String moduleVersion;
        private final long moduleProtocol;
        private final long runtimeProtocolMin;
        private final long runtimeProtocolMax;
        private final boolean legacyManifest;
        private final boolean profileManifest;
        private final String compatibilityMode;
        private final List<String> requiredCapabilities;
        private final List<GameProfile> gameProfiles;
        private final String moduleJarSha256;
        private final String entrypoint;
        private final List<String> modes;
        private final List<String> capabilities;
        private final List<String> targets;

        private ModuleManifest(String keyId, String moduleId, String modId,
                String moduleVersion, long moduleProtocol,
                long runtimeProtocolMin, long runtimeProtocolMax,
                boolean legacyManifest, boolean profileManifest,
                String compatibilityMode, List<String> requiredCapabilities,
                List<GameProfile> gameProfiles,
                String moduleJarSha256, String entrypoint, List<String> modes,
                List<String> capabilities, List<String> targets) {
            this.keyId = keyId;
            this.moduleId = moduleId;
            this.modId = modId;
            this.moduleVersion = moduleVersion;
            this.moduleProtocol = moduleProtocol;
            this.runtimeProtocolMin = runtimeProtocolMin;
            this.runtimeProtocolMax = runtimeProtocolMax;
            this.legacyManifest = legacyManifest;
            this.profileManifest = profileManifest;
            this.compatibilityMode = compatibilityMode;
            this.requiredCapabilities = requiredCapabilities;
            this.gameProfiles = gameProfiles;
            this.moduleJarSha256 = moduleJarSha256;
            this.entrypoint = entrypoint;
            this.modes = modes;
            this.capabilities = capabilities;
            this.targets = targets;
        }

        static ModuleManifest parse(Map<String, Object> object)
                throws BootstrapFailure {
            String schema = string(object, "schema");
            if (MODULE_SCHEMA_V1.equals(schema)) {
                return parseV1(object);
            }
            if (MODULE_SCHEMA_V3.equals(schema)) {
                return parseV2(object, true);
            }
            if (MODULE_SCHEMA_V4.equals(schema)) {
                return parseV4(object);
            }
            require(MODULE_SCHEMA_V2.equals(schema),
                    "module_manifest_schema_invalid");
            return parseV2(object, false);
        }

        private static ModuleManifest parseV1(Map<String, Object> object)
                throws BootstrapFailure {
            requireExactKeys(object, V1_KEYS,
                    "module_manifest_fields_invalid");
            require(MODULE_PRODUCT_ID.equals(string(object, "productId")),
                    "module_manifest_product_invalid");
            String moduleId = string(object, "moduleId");
            String modId = string(object, "modId");
            String moduleVersion = string(object, "moduleVersion");
            String entrypoint = string(object, "entrypoint");
            long moduleProtocol = integer(object, "moduleProtocol");
            require(MODULE_ID_PATTERN.matcher(moduleId).matches(),
                    "module_id_invalid");
            require(MOD_ID_PATTERN.matcher(modId).matches(),
                    "module_mod_id_invalid");
            require(VERSION_PATTERN.matcher(moduleVersion).matches(),
                    "module_version_invalid");
            require(ENTRYPOINT_PATTERN.matcher(entrypoint).matches(),
                    "module_entrypoint_invalid");
            require(moduleProtocol == MODULE_PROTOCOL_LEGACY,
                    "module_protocol_incompatible");
            return new ModuleManifest(
                    string(object, "keyId"), moduleId, modId, moduleVersion,
                    moduleProtocol,
                    integer(object, "runtimeProtocolMin"),
                    integer(object, "runtimeProtocolMax"),
                    true, false, MODULE_COMPATIBILITY_TRANSFORM, List.of(),
                    List.of(new GameProfile(string(object, "gameBuild"),
                            normalizeHash(string(object, "gameJarSha256"),
                                    "module_game_hash_invalid"))),
                    normalizeHash(string(object, "moduleJarSha256"),
                            "module_jar_hash_invalid"),
                    entrypoint,
                    stringList(object, "modes", 1, 4,
                            "module_modes_invalid"),
                    stringList(object, "capabilities", 1, 64,
                            "module_capabilities_invalid"),
                    targetList(object));
        }

        private static ModuleManifest parseV2(Map<String, Object> object,
                boolean profileManifest) throws BootstrapFailure {
            String compatibilityMode = string(object, "compatibilityMode");
            Set<String> keys;
            if (MODULE_COMPATIBILITY_TRANSFORM.equals(compatibilityMode)) {
                keys = profileManifest ? V3_TRANSFORM_KEYS : V2_TRANSFORM_KEYS;
            } else {
                require(MODULE_COMPATIBILITY_RUNTIME_ABI.equals(
                                compatibilityMode),
                        "module_compatibility_mode_invalid");
                keys = V2_RUNTIME_ABI_KEYS;
            }
            requireExactKeys(object, keys,
                    "module_manifest_fields_invalid");
            require(MODULE_PRODUCT_ID.equals(string(object, "productId")),
                    "module_manifest_product_invalid");
            String moduleId = string(object, "moduleId");
            String modId = string(object, "modId");
            String moduleVersion = string(object, "moduleVersion");
            String entrypoint = string(object, "entrypoint");
            long moduleProtocol = integer(object, "moduleProtocol");
            require(MODULE_ID_PATTERN.matcher(moduleId).matches(),
                    "module_id_invalid");
            require(MOD_ID_PATTERN.matcher(modId).matches(),
                    "module_mod_id_invalid");
            require(VERSION_PATTERN.matcher(moduleVersion).matches(),
                    "module_version_invalid");
            require(ENTRYPOINT_PATTERN.matcher(entrypoint).matches(),
                    "module_entrypoint_invalid");
            require(moduleProtocol == MODULE_PROTOCOL_LEGACY
                            || moduleProtocol == MODULE_PROTOCOL_CURRENT,
                    "module_protocol_incompatible");
            require(!profileManifest
                            || moduleProtocol == MODULE_PROTOCOL_CURRENT,
                    "module_protocol_incompatible");
            List<GameProfile> gameProfiles = List.of();
            if (MODULE_COMPATIBILITY_TRANSFORM.equals(compatibilityMode)) {
                gameProfiles = profileManifest
                        ? gameProfileList(object, "module_game_profiles_invalid")
                        : List.of(new GameProfile(string(object, "gameBuild"),
                                normalizeHash(string(object, "gameJarSha256"),
                                        "module_game_hash_invalid")));
            }
            return new ModuleManifest(
                    string(object, "keyId"), moduleId, modId, moduleVersion,
                    moduleProtocol,
                    integer(object, "runtimeProtocolMin"),
                    integer(object, "runtimeProtocolMax"),
                    false, profileManifest, compatibilityMode,
                    stringList(object, "requiredCapabilities", 0, 64,
                            "module_required_capabilities_invalid"),
                    gameProfiles,
                    normalizeHash(string(object, "moduleJarSha256"),
                            "module_jar_hash_invalid"),
                    entrypoint,
                    stringList(object, "modes", 1, 4,
                            "module_modes_invalid"),
                    stringList(object, "capabilities", 1, 64,
                            "module_capabilities_invalid"),
                    targetList(object));
        }

        private static ModuleManifest parseV4(Map<String, Object> object)
                throws BootstrapFailure {
            requireExactKeys(object, V4_TRANSFORM_KEYS,
                    "module_manifest_fields_invalid");
            require(MODULE_PRODUCT_ID.equals(string(object, "productId")),
                    "module_manifest_product_invalid");
            require(MODULE_COMPATIBILITY_TRANSFORM.equals(
                            string(object, "compatibilityMode")),
                    "module_v4_transform_required");
            String moduleId = string(object, "moduleId");
            String modId = string(object, "modId");
            String moduleVersion = string(object, "moduleVersion");
            String entrypoint = string(object, "entrypoint");
            long moduleProtocol = integer(object, "moduleProtocol");
            require(MODULE_ID_PATTERN.matcher(moduleId).matches(),
                    "module_id_invalid");
            require(MOD_ID_PATTERN.matcher(modId).matches(),
                    "module_mod_id_invalid");
            require(VERSION_PATTERN.matcher(moduleVersion).matches(),
                    "module_version_invalid");
            require(ENTRYPOINT_PATTERN.matcher(entrypoint).matches(),
                    "module_entrypoint_invalid");
            require(moduleProtocol == MODULE_PROTOCOL_CURRENT,
                    "module_protocol_incompatible");
            List<String> targets = targetList(object);
            require(!targets.isEmpty(), "module_transform_targets_missing");
            ModuleManifest manifest = new ModuleManifest(
                    string(object, "keyId"), moduleId, modId, moduleVersion,
                    moduleProtocol,
                    integer(object, "runtimeProtocolMin"),
                    integer(object, "runtimeProtocolMax"),
                    false, false, MODULE_COMPATIBILITY_TRANSFORM,
                    stringList(object, "requiredCapabilities", 0, 64,
                            "module_required_capabilities_invalid"),
                    List.of(),
                    normalizeHash(string(object, "moduleJarSha256"),
                            "module_jar_hash_invalid"),
                    entrypoint,
                    stringList(object, "modes", 1, 4,
                            "module_modes_invalid"),
                    stringList(object, "capabilities", 1, 64,
                            "module_capabilities_invalid"),
                    targets);
            manifest.classManifest = true;
            manifest.targetClasses = targetClassList(object, targets);
            return manifest;
        }

        private static Map<String, Set<String>> targetClassList(
                Map<String, Object> object, List<String> targets)
                throws BootstrapFailure {
            String code = "module_target_classes_invalid";
            Object raw = object.get("targetClasses");
            require(raw instanceof List<?>, code);
            List<?> values = (List<?>) raw;
            require(values.size() == targets.size(), code);
            LinkedHashMap<String, Set<String>> result = new LinkedHashMap<>();
            for (Object value : values) {
                require(value instanceof Map<?, ?>, code);
                @SuppressWarnings("unchecked")
                Map<String, Object> entry = (Map<String, Object>) value;
                requireExactKeys(entry, TARGET_CLASS_KEYS, code);
                Object name = entry.get("class");
                require(name instanceof String && targets.contains(name)
                                && !result.containsKey(name), code);
                Object hashes = entry.get("sha256");
                require(hashes instanceof List<?>, code);
                List<?> list = (List<?>) hashes;
                require(!list.isEmpty()
                                && list.size() <= MAX_TARGET_CLASS_HASHES,
                        code);
                LinkedHashSet<String> accepted = new LinkedHashSet<>();
                for (Object hash : list) {
                    require(hash instanceof String, code);
                    require(accepted.add(normalizeHash((String) hash, code)),
                            code);
                }
                result.put((String) name, Set.copyOf(accepted));
            }
            return Map.copyOf(result);
        }

        /**
         * First declared target whose bytes in the running game JAR are not
         * listed, or {@code null} when every target matches.
         */
        private String firstUnlistedTargetClass(Path gameJar)
                throws Exception {
            try (JarFile jar = new JarFile(gameJar.toFile(), false)) {
                for (String target : targets) {
                    JarEntry entry = jar.getJarEntry(target + ".class");
                    if (entry == null || entry.isDirectory()) {
                        return target;
                    }
                    byte[] bytes;
                    try (var input = jar.getInputStream(entry)) {
                        bytes = input.readNBytes(MAX_GAME_CLASS_BYTES + 1);
                    }
                    if (bytes.length > MAX_GAME_CLASS_BYTES
                            || !targetClasses.getOrDefault(target, Set.of())
                                    .contains(sha256(bytes))) {
                        return target;
                    }
                }
            }
            return null;
        }

        void validateCompatibility(CoreManifest coreManifest,
                GameSelection game) throws BootstrapFailure {
            require(SMBRuntimeBootstrapTrust.RELEASE_KEY_ID.equals(keyId),
                    "module_key_id_invalid");
            require(moduleProtocol == MODULE_PROTOCOL_LEGACY
                            || moduleProtocol == MODULE_PROTOCOL_CURRENT,
                    "module_protocol_incompatible");
            require(runtimeProtocolMin <= RUNTIME_PROTOCOL
                            && RUNTIME_PROTOCOL <= runtimeProtocolMax,
                    "module_runtime_protocol_incompatible");
            if (!legacyManifest) {
                for (String capability : requiredCapabilities) {
                    require(coreManifest.capabilities.contains(capability),
                            "module_required_capability_missing");
                }
            }
            if (classManifest) {
                // Bound to the bytes of each target class, not to the whole
                // game JAR: certified and structural games are both eligible.
                require(GAME_PROFILE_CERTIFIED.equals(game.status)
                                || GAME_PROFILE_STRUCTURAL.equals(game.status),
                        "module_game_profile_invalid");
                require(!targets.isEmpty(), "module_transform_targets_missing");
                String unlisted;
                try {
                    unlisted = firstUnlistedTargetClass(game.gameJar);
                } catch (Exception exception) {
                    throw new BootstrapFailure("module_target_class_unreadable");
                }
                if (unlisted != null) {
                    event("bootstrap_module_target_class_unlisted",
                            "module", moduleId, "class", unlisted);
                }
                require(unlisted == null, "module_target_class_incompatible");
            } else if (legacyManifest || MODULE_COMPATIBILITY_TRANSFORM.equals(
                    compatibilityMode)) {
                // A transform rewrites exact game bytes, so it runs only on a
                // certified profile the module itself lists.
                require(GAME_PROFILE_CERTIFIED.equals(game.status),
                        "module_transform_requires_certified_game");
                boolean buildListed = false;
                boolean profileListed = false;
                for (GameProfile profile : gameProfiles) {
                    if (profile.gameBuild.equals(game.gameBuild)) {
                        buildListed = true;
                        profileListed |= profile.gameJarSha256.equals(
                                game.gameJarSha256);
                    }
                }
                require(buildListed, "module_game_build_incompatible");
                require(profileListed, "module_game_hash_incompatible");
                if (!legacyManifest) {
                    require(!targets.isEmpty(),
                            "module_transform_targets_missing");
                }
            } else {
                require(MODULE_COMPATIBILITY_RUNTIME_ABI.equals(
                                compatibilityMode),
                        "module_compatibility_mode_invalid");
                require(targets.isEmpty(),
                        "module_runtime_abi_targets_forbidden");
            }
            require(!modes.isEmpty()
                            && modes.stream().allMatch(mode ->
                                    "client".equals(mode)
                                            || "server".equals(mode)),
                    "module_modes_invalid");
            if (moduleProtocol == MODULE_PROTOCOL_LEGACY) {
                require(modes.size() == 1 && modes.contains("client"),
                        "module_legacy_mode_invalid");
            }
        }

        private static List<String> stringList(Map<String, Object> object,
                String key, int minimum, int maximum, String code)
                throws BootstrapFailure {
            Object raw = object.get(key);
            require(raw instanceof List<?>, code);
            List<?> values = (List<?>) raw;
            require(values.size() >= minimum && values.size() <= maximum,
                    code);
            ArrayList<String> result = new ArrayList<>(values.size());
            HashSet<String> unique = new HashSet<>();
            for (Object value : values) {
                require(value instanceof String, code);
                String item = (String) value;
                require(CAPABILITY_PATTERN.matcher(item).matches()
                                && unique.add(item),
                        code);
                result.add(item);
            }
            return List.copyOf(result);
        }

        private static List<String> targetList(Map<String, Object> object)
                throws BootstrapFailure {
            Object raw = object.get("targets");
            require(raw instanceof List<?>, "module_targets_invalid");
            List<?> values = (List<?>) raw;
            require(values.size() <= MAX_MODULE_TARGETS,
                    "module_targets_invalid");
            ArrayList<String> result = new ArrayList<>(values.size());
            HashSet<String> unique = new HashSet<>();
            for (Object value : values) {
                require(value instanceof String,
                        "module_targets_invalid");
                String target = (String) value;
                require(target.startsWith("zombie/")
                                && !target.endsWith("/")
                                && target.indexOf('.') < 0
                                && target.indexOf(',') < 0
                                && target.indexOf('\t') < 0
                                && unique.add(target),
                        "module_targets_invalid");
                result.add(target);
            }
            return List.copyOf(result);
        }
    }

    private static final class CoreManifest {
        private static final Set<String> KEYS = Set.of("schema", "productId",
                "keyId", "releaseSequence", "coreVersion", "runtimeProtocol",
                "bootstrapMin", "bootstrapMax", "gameBuild", "gameJarSha256",
                "coreJarSha256", "capabilities");
        private static final Set<String> KEYS_V2 = Set.of("schema",
                "productId", "keyId", "releaseSequence", "coreVersion",
                "runtimeProtocol", "bootstrapMin", "bootstrapMax",
                "coreJarSha256", "capabilities", "gameProfiles",
                "uncertifiedGamePolicy");

        private final String keyId;
        private final long releaseSequence;
        private final String coreVersion;
        private final long runtimeProtocol;
        private final String bootstrapMin;
        private final String bootstrapMax;
        private final List<GameProfile> gameProfiles;
        private final String uncertifiedGamePolicy;
        private final String coreJarSha256;
        private final List<String> capabilities;

        private CoreManifest(String keyId, long releaseSequence,
                String coreVersion, long runtimeProtocol, String bootstrapMin,
                String bootstrapMax, List<GameProfile> gameProfiles,
                String uncertifiedGamePolicy,
                String coreJarSha256, List<String> capabilities) {
            this.keyId = keyId;
            this.releaseSequence = releaseSequence;
            this.coreVersion = coreVersion;
            this.runtimeProtocol = runtimeProtocol;
            this.bootstrapMin = bootstrapMin;
            this.bootstrapMax = bootstrapMax;
            this.gameProfiles = gameProfiles;
            this.uncertifiedGamePolicy = uncertifiedGamePolicy;
            this.coreJarSha256 = coreJarSha256;
            this.capabilities = capabilities;
        }

        /**
         * Schema v1 pins one game JAR and never admits another; schema v2
         * lists certified profiles and states what happens to any other JAR.
         */
        static CoreManifest parse(Map<String, Object> object, boolean v2)
                throws BootstrapFailure {
            requireExactKeys(object, v2 ? KEYS_V2 : KEYS,
                    "core_manifest_fields_invalid");
            require((v2 ? CORE_SCHEMA_V2 : CORE_SCHEMA).equals(
                            string(object, "schema")),
                    "core_manifest_schema_invalid");
            require(PRODUCT_ID.equals(string(object, "productId")),
                    "core_manifest_product_invalid");
            Object rawCapabilities = object.get("capabilities");
            require(rawCapabilities instanceof List<?>,
                    "core_manifest_field_type_invalid");
            List<?> rawList = (List<?>) rawCapabilities;
            require(!rawList.isEmpty() && rawList.size() <= 64,
                    "core_manifest_capabilities_invalid");
            List<String> capabilities = new ArrayList<>(rawList.size());
            Set<String> unique = new HashSet<>();
            for (Object raw : rawList) {
                require(raw instanceof String,
                        "core_manifest_capabilities_invalid");
                String capability = (String) raw;
                require(CAPABILITY_PATTERN.matcher(capability).matches()
                                && unique.add(capability),
                        "core_manifest_capabilities_invalid");
                capabilities.add(capability);
            }
            long sequence = integer(object, "releaseSequence");
            require(sequence >= 0, "core_manifest_sequence_invalid");
            List<GameProfile> gameProfiles;
            String policy;
            if (v2) {
                gameProfiles = gameProfileList(object,
                        "core_manifest_game_profiles_invalid");
                policy = string(object, "uncertifiedGamePolicy");
            } else {
                gameProfiles = List.of(new GameProfile(
                        string(object, "gameBuild"),
                        normalizeHash(string(object, "gameJarSha256"),
                                "core_manifest_game_hash_invalid")));
                policy = POLICY_REJECT;
            }
            return new CoreManifest(string(object, "keyId"), sequence,
                    string(object, "coreVersion"),
                    integer(object, "runtimeProtocol"),
                    string(object, "bootstrapMin"),
                    string(object, "bootstrapMax"),
                    gameProfiles, policy,
                    normalizeHash(string(object, "coreJarSha256"),
                            "core_manifest_core_hash_invalid"),
                    List.copyOf(capabilities));
        }

        void validateCompatibility() throws BootstrapFailure {
            require(SMBRuntimeBootstrapTrust.RELEASE_KEY_ID.equals(keyId),
                    "core_manifest_key_id_invalid");
            require(runtimeProtocol == RUNTIME_PROTOCOL,
                    "core_runtime_protocol_incompatible");
            require(VERSION_PATTERN.matcher(coreVersion).matches(),
                    "core_version_invalid");
            require(VERSION_PATTERN.matcher(bootstrapMin).matches()
                            && VERSION_PATTERN.matcher(bootstrapMax).matches(),
                    "bootstrap_range_invalid");
            require(compareVersions(bootstrapMin, VERSION) <= 0
                            && compareVersions(VERSION, bootstrapMax) <= 0,
                    "bootstrap_version_incompatible");
            for (GameProfile profile : gameProfiles) {
                require(BUILD_PATTERN.matcher(profile.gameBuild).matches(),
                        "game_build_invalid");
            }
            require(POLICY_REJECT.equals(uncertifiedGamePolicy)
                            || POLICY_STRUCTURAL.equals(uncertifiedGamePolicy),
                    "core_manifest_policy_invalid");
        }

        private static int compareVersions(String left, String right) {
            String[] leftParts = left.split("\\.");
            String[] rightParts = right.split("\\.");
            for (int index = 0; index < 3; index++) {
                int comparison = Integer.compare(Integer.parseInt(leftParts[index]),
                        Integer.parseInt(rightParts[index]));
                if (comparison != 0) {
                    return comparison;
                }
            }
            return 0;
        }
    }

    private static final Set<String> GAME_PROFILE_KEYS =
            Set.of("gameBuild", "gameJarSha256");

    private static List<GameProfile> gameProfileList(Map<String, Object> object,
            String code) throws BootstrapFailure {
        Object raw = object.get("gameProfiles");
        require(raw instanceof List<?>, code);
        List<?> values = (List<?>) raw;
        require(!values.isEmpty() && values.size() <= MAX_GAME_PROFILES, code);
        ArrayList<GameProfile> result = new ArrayList<>(values.size());
        HashSet<String> hashes = new HashSet<>();
        for (Object value : values) {
            require(value instanceof Map<?, ?>, code);
            @SuppressWarnings("unchecked")
            Map<String, Object> entry = (Map<String, Object>) value;
            requireExactKeys(entry, GAME_PROFILE_KEYS, code);
            String gameBuild = string(entry, "gameBuild");
            String hash = normalizeHash(string(entry, "gameJarSha256"), code);
            require(BUILD_PATTERN.matcher(gameBuild).matches()
                            && hashes.add(hash), code);
            result.add(new GameProfile(gameBuild, hash));
        }
        return List.copyOf(result);
    }

    private static final class GameProfile {
        private final String gameBuild;
        private final String gameJarSha256;

        private GameProfile(String gameBuild, String gameJarSha256) {
            this.gameBuild = gameBuild;
            this.gameJarSha256 = gameJarSha256;
        }
    }

    /** The profile selected for the game JAR this process is running. */
    static final class GameSelection {
        final Path gameJar;
        final String status;
        final String gameBuild;
        final String gameJarSha256;

        private GameSelection(Path gameJar, String status, String gameBuild,
                String gameJarSha256) {
            this.gameJar = gameJar;
            this.status = status;
            this.gameBuild = gameBuild;
            this.gameJarSha256 = gameJarSha256;
        }
    }

    private static final class CoreManifestFiles {
        private final Path manifest;
        private final Path signature;
        private final boolean v2;

        private CoreManifestFiles(Path manifest, Path signature, boolean v2) {
            this.manifest = manifest;
            this.signature = signature;
            this.v2 = v2;
        }
    }

    private static final class BootstrapFailure extends Exception {
        private static final long serialVersionUID = 1L;
        private final String code;

        private BootstrapFailure(String code) {
            super(code, null, false, false);
            this.code = code;
        }
    }

    private static final class JsonParser {
        private final String text;
        private int position;
        private int depth;

        private JsonParser(String text) {
            this.text = text;
        }

        Object parse() {
            skipWhitespace();
            Object value = value();
            skipWhitespace();
            if (position != text.length()) {
                throw new IllegalArgumentException("trailing");
            }
            return value;
        }

        private Object value() {
            if (position >= text.length()) {
                throw new IllegalArgumentException("eof");
            }
            char current = text.charAt(position);
            if (current == '{') {
                return object();
            }
            if (current == '[') {
                return array();
            }
            if (current == '"') {
                return stringValue();
            }
            if (current == '-' || (current >= '0' && current <= '9')) {
                return number();
            }
            throw new IllegalArgumentException("token");
        }

        private Map<String, Object> object() {
            enter();
            position++;
            skipWhitespace();
            Map<String, Object> result = new LinkedHashMap<>();
            if (consume('}')) {
                leave();
                return result;
            }
            while (true) {
                if (position >= text.length() || text.charAt(position) != '"') {
                    throw new IllegalArgumentException("object key");
                }
                String key = stringValue();
                if (key.length() > 128 || result.containsKey(key)) {
                    throw new IllegalArgumentException("duplicate key");
                }
                skipWhitespace();
                requireChar(':');
                skipWhitespace();
                result.put(key, value());
                if (result.size() > 64) {
                    throw new IllegalArgumentException("object size");
                }
                skipWhitespace();
                if (consume('}')) {
                    leave();
                    return result;
                }
                requireChar(',');
                skipWhitespace();
            }
        }

        private List<Object> array() {
            enter();
            position++;
            skipWhitespace();
            List<Object> result = new ArrayList<>();
            if (consume(']')) {
                leave();
                return result;
            }
            while (true) {
                result.add(value());
                if (result.size() > 128) {
                    throw new IllegalArgumentException("array size");
                }
                skipWhitespace();
                if (consume(']')) {
                    leave();
                    return result;
                }
                requireChar(',');
                skipWhitespace();
            }
        }

        private String stringValue() {
            requireChar('"');
            StringBuilder result = new StringBuilder();
            while (position < text.length()) {
                char current = text.charAt(position++);
                if (current == '"') {
                    if (result.length() > 4096) {
                        throw new IllegalArgumentException("string size");
                    }
                    return result.toString();
                }
                if (current < 0x20) {
                    throw new IllegalArgumentException("control");
                }
                if (current != '\\') {
                    result.append(current);
                    continue;
                }
                if (position >= text.length()) {
                    throw new IllegalArgumentException("escape");
                }
                char escaped = text.charAt(position++);
                switch (escaped) {
                    case '"', '\\', '/' -> result.append(escaped);
                    case 'b' -> result.append('\b');
                    case 'f' -> result.append('\f');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    case 't' -> result.append('\t');
                    case 'u' -> result.append(unicodeEscape());
                    default -> throw new IllegalArgumentException("escape");
                }
                if (result.length() > 4096) {
                    throw new IllegalArgumentException("string size");
                }
            }
            throw new IllegalArgumentException("string eof");
        }

        private char unicodeEscape() {
            if (position + 4 > text.length()) {
                throw new IllegalArgumentException("unicode");
            }
            int value = 0;
            for (int index = 0; index < 4; index++) {
                int digit = Character.digit(text.charAt(position++), 16);
                if (digit < 0) {
                    throw new IllegalArgumentException("unicode");
                }
                value = (value << 4) | digit;
            }
            return (char) value;
        }

        private Long number() {
            int start = position;
            if (text.charAt(position) == '-') {
                position++;
            }
            if (position >= text.length()) {
                throw new IllegalArgumentException("number");
            }
            if (text.charAt(position) == '0') {
                position++;
                if (position < text.length()
                        && Character.isDigit(text.charAt(position))) {
                    throw new IllegalArgumentException("leading zero");
                }
            } else {
                int digits = 0;
                while (position < text.length()
                        && Character.isDigit(text.charAt(position))) {
                    position++;
                    digits++;
                }
                if (digits == 0) {
                    throw new IllegalArgumentException("number");
                }
            }
            try {
                return Long.parseLong(text.substring(start, position));
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException("number", exception);
            }
        }

        private void enter() {
            depth++;
            if (depth > 8) {
                throw new IllegalArgumentException("depth");
            }
        }

        private void leave() {
            depth--;
        }

        private void skipWhitespace() {
            while (position < text.length()) {
                char current = text.charAt(position);
                if (current != ' ' && current != '\t'
                        && current != '\r' && current != '\n') {
                    return;
                }
                position++;
            }
        }

        private boolean consume(char expected) {
            if (position < text.length() && text.charAt(position) == expected) {
                position++;
                return true;
            }
            return false;
        }

        private void requireChar(char expected) {
            if (!consume(expected)) {
                throw new IllegalArgumentException("expected " + expected);
            }
        }
    }
}
