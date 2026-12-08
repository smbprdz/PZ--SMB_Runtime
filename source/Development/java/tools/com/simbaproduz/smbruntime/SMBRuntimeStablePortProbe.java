package com.simbaproduz.smbruntime;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Build-only proof of the host target against real game profiles.
 *
 * <p>One scenario per JVM, because the admitted profile is process-wide:
 * <ul>
 * <li>{@code certified <jar> <jarSha256> <exposerSha256> <gameBuild>}: an
 * audited profile transforms for client and server, rejects a duplicate
 * hook and accepts the CoopMaster of its own JAR for the Host server;</li>
 * <li>{@code structural <jar> <workDir>}: a copy of the JAR with a
 * structurally identical but unaudited host target is admitted only through a
 * structural handoff and then transforms;</li>
 * <li>{@code unknown <jar> <workDir>}: the same copy without a handoff is
 * refused and its host target is not transformed;</li>
 * <li>{@code broken <jar> <workDir>}: a host target with two returns is
 * refused even under a structural handoff.</li>
 * </ul>
 */
public final class SMBRuntimeStablePortProbe {
    private static final int MAX_TARGET_BYTES = 1024 * 1024;

    private SMBRuntimeStablePortProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        require(arguments.length >= 1, "scenario is required");
        switch (arguments[0]) {
            case "certified" -> certified(arguments);
            case "structural", "unknown", "broken" -> variant(arguments);
            default -> throw new IllegalArgumentException(
                    "unknown scenario " + arguments[0]);
        }
    }

    private static void certified(String[] arguments) throws Exception {
        require(arguments.length == 5,
                "certified expects JAR, JAR hash, host target hash, build");
        Path gameJar = Path.of(arguments[1]).toAbsolutePath().normalize();
        String gameHash = normalizeHash(arguments[2], "game JAR");
        String targetHash = normalizeHash(arguments[3], "host target");
        String gameBuild = arguments[4];
        require(Files.isRegularFile(gameJar), "game JAR is missing");
        require(gameHash.equals(sha256(gameJar)), "game JAR hash mismatch");
        boolean listed = false;
        for (SMBRuntimeConstants.CertifiedProfile profile
                : SMBRuntimeConstants.CERTIFIED_PROFILES) {
            listed |= profile.gameBuild().equals(gameBuild)
                    && profile.gameJarSha256().equals(gameHash)
                    && profile.exposerClassSha256().equals(targetHash);
        }
        require(listed, "profile is not in the core certified list");
        byte[] original = readHostTarget(gameJar);
        int major = classMajor(original);
        require(major == SMBRuntimeConstants.EXPECTED_CLASS_MAJOR,
                "host target class major mismatch");
        require(targetHash.equals(sha256(original)),
                "host target bytes changed");
        String admission = SMBRuntimeGameProfiles.admit(gameJar, gameHash);
        require(admission == null, "certified profile refused: " + admission
                + " " + SMBRuntimeGameProfiles.lastDetail());
        require(SMBRuntimeGameProfiles.CERTIFIED.equals(
                        SMBRuntimeGameProfiles.selectedStatus()),
                "certified profile not selected");
        byte[] client = new SMBRuntimeTransformer().transformOffline(
                SMBRuntimeConstants.EXPOSER_CLASS, original);
        require(client != null && client.length > original.length,
                "client host transform failed");
        var canonical = ClassLoader.getSystemClassLoader();
        var foreign = new ClassLoader(canonical) {};
        require(new SMBRuntimeTransformer().transform(null, canonical,
                        SMBRuntimeConstants.EXPOSER_CLASS, null, null, original)
                        != null,
                "canonical instrumentation refused the Exposer");
        require(new SMBRuntimeTransformer().transform(null, foreign,
                        SMBRuntimeConstants.EXPOSER_CLASS, null, null, original)
                        == null,
                "foreign loader received the Exposer hook");
        require(SMBRuntimeTransformer.lateHook(false).transform(null, foreign,
                        SMBRuntimeConstants.EXPOSER_CLASS, null, null, original)
                        == null,
                "late Exposer hook escaped the loader guard");
        byte[] server = SMBRuntimeTransformer.serverBridgeOnly()
                .transformOffline(SMBRuntimeConstants.EXPOSER_CLASS, original);
        require(server != null && server.length > original.length,
                "server host transform failed");
        require(new SMBRuntimeTransformer().transformOffline(
                        "zombie/fixture/Unrelated", original) == null,
                "unrelated class was transformed");
        require(new SMBRuntimeTransformer().transformOffline(
                        SMBRuntimeConstants.EXPOSER_CLASS, client) == null,
                "duplicate host hook was accepted");
        // The Host button server must get Runtime on every certified JAR.
        byte[] coop = readClass(gameJar, SMBRuntimeConstants.COOP_MASTER_CLASS);
        String coopHash = sha256(coop);
        require(SMBRuntimeGameProfiles.acceptsCoopMaster(coopHash),
                "certified profile refuses its own CoopMaster");
        byte[] coopClient = new SMBRuntimeTransformer().transformOffline(
                SMBRuntimeConstants.COOP_MASTER_CLASS, coop);
        require(coopClient != null && coopClient.length > coop.length,
                "client CoopMaster transform failed");
        require(new SMBRuntimeTransformer().transform(null, canonical,
                        SMBRuntimeConstants.COOP_MASTER_CLASS, null, null, coop)
                        != null,
                "canonical instrumentation refused the CoopMaster");
        require(SMBRuntimeTransformer.lateCoopHook().transform(null, foreign,
                        SMBRuntimeConstants.COOP_MASTER_CLASS, null, null, coop)
                        == null,
                "late CoopMaster hook escaped the loader guard");
        require(SMBRuntimeTransformer.serverBridgeOnly().transformOffline(
                        SMBRuntimeConstants.COOP_MASTER_CLASS, coop) == null,
                "server transformer touched the CoopMaster");
        System.out.println("SMB_RUNTIME_STABLE_PORT_PROBE_PASS"
                + " scenario=certified gameBuild=" + gameBuild
                + " gameJarSha256=" + gameHash
                + " hostTargetSha256=" + targetHash
                + " classMajor=" + major
                + " clientTransform=true serverTransform=true"
                + " duplicateRejected=true"
                + " coopMasterSha256=" + coopHash
                + " hostCoopAccepted=true");
    }

    private static void variant(String[] arguments) throws Exception {
        require(arguments.length == 3, arguments[0]
                + " expects JAR and work directory");
        String scenario = arguments[0];
        Path gameJar = Path.of(arguments[1]).toAbsolutePath().normalize();
        Path work = Path.of(arguments[2]).toAbsolutePath().normalize();
        Files.createDirectories(work);
        byte[] original = readHostTarget(gameJar);
        byte[] target = "broken".equals(scenario)
                ? breakStructure(original) : unauditedVariant(original);
        require(!sha256(target).equals(sha256(original)),
                "variant did not change the host target");
        Path variantJar = work.resolve(scenario + "-projectzomboid.jar");
        writeVariantJar(gameJar, variantJar, target);
        String variantHash = sha256(variantJar);
        for (SMBRuntimeConstants.CertifiedProfile profile
                : SMBRuntimeConstants.CERTIFIED_PROFILES) {
            require(!profile.gameJarSha256().equals(variantHash),
                    "variant JAR collides with a certified profile");
        }
        if (!"unknown".equals(scenario)) {
            SMBRuntimeGameProfiles.configure(SMBRuntimeGameProfiles.STRUCTURAL,
                    SMBRuntimeGameProfiles.UNCERTIFIED_BUILD, variantHash);
        }
        String admission = SMBRuntimeGameProfiles.admit(variantJar,
                variantHash);
        byte[] client = new SMBRuntimeTransformer().transformOffline(
                SMBRuntimeConstants.EXPOSER_CLASS, target);
        switch (scenario) {
            case "structural" -> {
                require(admission == null, "structural profile refused: "
                        + admission + " "
                        + SMBRuntimeGameProfiles.lastDetail());
                require(SMBRuntimeGameProfiles.STRUCTURAL.equals(
                                SMBRuntimeGameProfiles.selectedStatus()),
                        "structural profile not selected");
                require(client != null && client.length > target.length,
                        "structural host transform failed");
                require(new SMBRuntimeTransformer().transformOffline(
                                SMBRuntimeConstants.EXPOSER_CLASS, client)
                                == null,
                        "duplicate host hook was accepted");
            }
            case "unknown" -> {
                require("game_jar_hash_mismatch".equals(admission),
                        "unknown JAR was not refused: " + admission);
                require(client == null,
                        "unaudited host target transformed without handoff");
            }
            default -> {
                require(admission == null,
                        "broken scenario must reach the transformer: "
                                + admission);
                require(client == null,
                        "host target with two returns was transformed");
            }
        }
        Files.deleteIfExists(variantJar);
        System.out.println("SMB_RUNTIME_STABLE_PORT_PROBE_PASS"
                + " scenario=" + scenario
                + " variantJarSha256=" + variantHash
                + " admission=" + (admission == null ? "admitted" : admission)
                + " transformed=" + (client != null));
    }

    /** Same structure, different bytes: one extra private synthetic field. */
    private static byte[] unauditedVariant(byte[] original) {
        ClassNode node = read(original);
        node.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC
                | Opcodes.ACC_SYNTHETIC, "smb$probeVariant", "I", null, null));
        return write(node);
    }

    /** Adds a second RETURN to exposeAll, which the transformer must refuse. */
    private static byte[] breakStructure(byte[] original) {
        ClassNode node = read(original);
        MethodNode exposeAll = null;
        for (MethodNode method : node.methods) {
            if ("exposeAll".equals(method.name) && "()V".equals(method.desc)) {
                exposeAll = method;
            }
        }
        require(exposeAll != null, "exposeAll is missing from the target");
        exposeAll.instructions.insert(new InsnNode(Opcodes.RETURN));
        return write(node);
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode(Opcodes.ASM9);
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static void writeVariantJar(Path source, Path destination,
            byte[] target) throws IOException {
        String targetEntry = SMBRuntimeConstants.EXPOSER_CLASS + ".class";
        try (ZipFile input = new ZipFile(source.toFile());
                OutputStream file = Files.newOutputStream(destination);
                ZipOutputStream output = new ZipOutputStream(file)) {
            Enumeration<? extends ZipEntry> entries = input.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                output.putNextEntry(new ZipEntry(entry.getName()));
                if (targetEntry.equals(entry.getName())) {
                    output.write(target);
                } else if (!entry.isDirectory()) {
                    try (InputStream stream = input.getInputStream(entry)) {
                        stream.transferTo(output);
                    }
                }
                output.closeEntry();
            }
        }
    }

    private static byte[] readHostTarget(Path gameJar) throws IOException {
        return readClass(gameJar, SMBRuntimeConstants.EXPOSER_CLASS);
    }

    private static byte[] readClass(Path gameJar, String internalName)
            throws IOException {
        String entryName = internalName + ".class";
        try (ZipFile archive = new ZipFile(gameJar.toFile())) {
            ZipEntry entry = archive.getEntry(entryName);
            require(entry != null && !entry.isDirectory(),
                    "host target entry is missing");
            require(entry.getSize() > 0
                            && entry.getSize() <= MAX_TARGET_BYTES,
                    "host target size is invalid");
            try (InputStream stream = archive.getInputStream(entry)) {
                byte[] bytes = stream.readNBytes(MAX_TARGET_BYTES + 1);
                require(bytes.length <= MAX_TARGET_BYTES,
                        "host target exceeds size limit");
                return bytes;
            }
        }
    }

    private static int classMajor(byte[] bytes) {
        require(bytes.length >= 8, "host target is truncated");
        return ((bytes[6] & 0xff) << 8) | (bytes[7] & 0xff);
    }

    private static String sha256(Path path)
            throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = stream.read(buffer)) >= 0) {
                if (read > 0) {
                    digest.update(buffer, 0, read);
                }
            }
        }
        return HexFormat.of().withUpperCase().formatHex(digest.digest());
    }

    private static String sha256(byte[] bytes)
            throws NoSuchAlgorithmException {
        return HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String normalizeHash(String value, String label) {
        String normalized = value == null ? "" : value.trim().toUpperCase();
        require(normalized.matches("[0-9A-F]{64}"),
                label + " hash is invalid");
        return normalized;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
