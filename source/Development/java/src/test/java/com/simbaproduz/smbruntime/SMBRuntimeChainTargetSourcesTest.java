package com.simbaproduz.smbruntime;

import com.simbaproduz.fixture.chainsources.legacy.LegacySourceLeaf;
import com.simbaproduz.fixture.chainsources.member.MemberSourceLeaf;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeExecutionRoute;
import com.simbaproduz.smbruntime.api.v2.SMBRuntimeMode;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Chain-shared target read from a copy ahead of the game JAR (a performance
 * mod). Every owner judges those bytes against its own signed v4 list: an
 * owner that did not list them fails alone as
 * {@code rejected_target_source_unlisted} and never transforms them, the
 * owners that listed them are proven and composed on them, and the result
 * does not depend on the order of the leaves. One scenario per process.
 *
 * <p>The v4 sidecars are signed with an Ed25519 key generated in memory for
 * the run; the test stand-in of the bootstrap trust anchor carries its public
 * half. No release key is involved.</p>
 */
public final class SMBRuntimeChainTargetSourcesTest {
    private static final String TARGET = "zombie/fixture/Target";
    private static final String TRUST =
            "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeBootstrapTrust";

    private SMBRuntimeChainTargetSourcesTest() {
    }

    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        Path gameJar = Path.of(args[1]).toAbsolutePath().normalize();
        if ("make-copy".equals(scenario)) {
            makeCopy(gameJar, Path.of(args[2]).toAbsolutePath().normalize());
            System.out.println("SMB_RUNTIME_CHAIN_SOURCES_PASS " + scenario);
            return;
        }
        Path legacyJar = Path.of(args[2]).toAbsolutePath().normalize();
        Path memberJar = Path.of(args[3]).toAbsolutePath().normalize();
        byte[] jarBytes = readJar(gameJar);
        SMBRuntimeTargetSources.Source effective =
                SMBRuntimeTargetSources.effective(TARGET);
        require(effective != null, "fixture target not on the class path");
        byte[] input = effective.bytes();
        boolean copyAhead = !Arrays.equals(input, jarBytes);
        String jarHash = sha256(jarBytes);
        String copyHash = sha256(input);

        KeyPair keys = KeyPairGenerator.getInstance("Ed25519")
                .generateKeyPair();
        Field anchor = Class.forName(TRUST).getDeclaredField(
                "RELEASE_PUBLIC_KEY_X509_BASE64");
        anchor.setAccessible(true);
        anchor.set(null, Base64.getEncoder().encodeToString(
                keys.getPublic().getEncoded()));
        if ("bad-signature".equals(scenario)) {
            badSignature(memberJar, jarHash, keys);
            System.out.println("SMB_RUNTIME_CHAIN_SOURCES_PASS " + scenario);
            return;
        }

        boolean legacyLists;
        boolean memberLists;
        boolean memberFirst = scenario.endsWith("-reversed");
        switch (scenario) {
            case "jar-bytes", "both-list" -> {
                legacyLists = true;
                memberLists = true;
            }
            case "legacy-lists", "legacy-lists-reversed" -> {
                legacyLists = true;
                memberLists = false;
            }
            case "member-lists", "member-lists-reversed" -> {
                legacyLists = false;
                memberLists = true;
            }
            case "none-list" -> {
                legacyLists = false;
                memberLists = false;
            }
            default -> throw new IllegalArgumentException(
                    "unknown scenario: " + scenario);
        }
        require(copyAhead == !"jar-bytes".equals(scenario),
                "class path does not match the scenario: copyAhead="
                        + copyAhead);
        writeSidecar(legacyJar, LegacySourceLeaf.ID, legacyLists
                ? List.of(jarHash, copyHash) : List.of(jarHash),
                keys.getPrivate());
        writeSidecar(memberJar, MemberSourceLeaf.ID, memberLists
                ? List.of(jarHash, copyHash) : List.of(jarHash),
                keys.getPrivate());

        String legacy = descriptor(LegacySourceLeaf.ID, "SMB_FixtureSourceLegacy",
                LegacySourceLeaf.class.getName(), false);
        String member = descriptor(MemberSourceLeaf.ID, "SMB_FixtureSourceMember",
                MemberSourceLeaf.class.getName(), true);
        SMBRuntimeAgent.configureModules(memberFirst
                ? new String[] {member, legacy} : new String[] {legacy, member});
        SMBRuntimeV2Dispatcher dispatcher = SMBRuntimeModulesV2.prepare(
                gameJar, SMBRuntimeMode.CLIENT,
                SMBRuntimeExecutionRoute.INSTRUMENTATION, Set.of());
        boolean legacyActive = legacyLists || !copyAhead;
        boolean memberActive = memberLists || !copyAhead;
        // The unlisted label is the host state right after preflight; the
        // activation snapshot of 0.7.2 writes the dispatcher state back.
        String prepared = SMBRuntimeModulesV2.statusSummary();
        require(prepared.contains(LegacySourceLeaf.ID + "=" + (legacyActive
                        ? "prepared_client" : "rejected_target_source_unlisted")),
                "legacy preflight state mismatch: " + prepared);
        require(prepared.contains(MemberSourceLeaf.ID + "=" + (memberActive
                        ? "prepared_client" : "rejected_target_source_unlisted")),
                "member preflight state mismatch: " + prepared);
        SMBRuntimeModulesV2.activate();
        String status = SMBRuntimeModulesV2.statusSummary();
        Set<String> active = dispatcher.snapshot().activeModules();
        require(active.contains(LegacySourceLeaf.ID) == legacyActive,
                "legacy activation mismatch: " + status);
        require(active.contains(MemberSourceLeaf.ID) == memberActive,
                "member activation mismatch: " + status);
        if (copyAhead) {
            require(legacyLists || !LegacySourceLeaf.SEEN.contains(copyHash),
                    "legacy leaf transformed bytes it did not sign");
            require(memberLists || !MemberSourceLeaf.SEEN.contains(copyHash),
                    "member leaf transformed bytes it did not sign");
        }
        byte[] expected = input;
        if (legacyActive) {
            expected = new LegacySourceLeaf().transformClass(TARGET, expected);
        }
        if (memberActive) {
            expected = new MemberSourceLeaf().transformClass(TARGET, expected);
        }
        byte[] output = dispatcher.transformClass(TARGET, input);
        if (legacyActive || memberActive) {
            require(output != null && Arrays.equals(output, expected),
                    "host output differs from the signed chain");
        } else {
            require(output == null
                            && dispatcher.snapshot().approvedTargets().isEmpty(),
                    "a target nobody signed was approved");
        }
        System.out.println("SMB_RUNTIME_CHAIN_SOURCES_PASS " + scenario
                + " copyAhead=" + copyAhead + " prepared=" + prepared
                + " status=" + status
                + " output=" + (output == null ? "none" : sha256(output)));
    }

    /**
     * Revisao 3 (A2.2): every bad signature is {@code v4_signature_invalid},
     * whether the JDK verifier returns {@code false} (a well-formed signature
     * of other bytes) or throws (an R half that is not a curve point), and
     * the bridge suite's p3 fixture (bit 0 of byte 0 flipped) is refused the
     * same way whichever of the two paths the JDK takes for it.
     */
    private static void badSignature(Path memberJar, String jarHash,
            KeyPair keys) throws Exception {
        writeSidecar(memberJar, MemberSourceLeaf.ID, List.of(jarHash),
                keys.getPrivate());
        require("signed".equals(sidecarStatus()),
                "valid sidecar was not accepted: " + sidecarStatus());
        Path directory = memberJar.getParent();
        Path signature = directory.resolve(SMBRuntimeTargetSources.SIGNATURE_V4);
        byte[] manifest = Files.readAllBytes(
                directory.resolve(SMBRuntimeTargetSources.MANIFEST_V4));
        byte[] valid = Base64.getDecoder().decode(Files.readString(signature,
                StandardCharsets.US_ASCII).trim());

        Signature other = Signature.getInstance("Ed25519");
        other.initSign(keys.getPrivate());
        other.update("another manifest".getBytes(StandardCharsets.UTF_8));
        byte[] wrong = other.sign();
        require(!verifies(keys, manifest, wrong),
                "fixture signature of other bytes verified");
        writeSignature(signature, wrong);
        require("v4_signature_invalid".equals(sidecarStatus()),
                "signature of other bytes: " + sidecarStatus());

        byte[] malformed = null;
        for (int y = 2; y < 512 && malformed == null; y++) {
            byte[] candidate = valid.clone();
            Arrays.fill(candidate, 0, 32, (byte) 0);
            candidate[0] = (byte) y;
            candidate[1] = (byte) (y >>> 8);
            try {
                verifies(keys, manifest, candidate);
            } catch (SignatureException undecodable) {
                malformed = candidate;
            }
        }
        require(malformed != null, "no undecodable R found for the fixture");
        writeSignature(signature, malformed);
        require("v4_signature_invalid".equals(sidecarStatus()),
                "signature whose verify throws: " + sidecarStatus());

        byte[] flipped = valid.clone();
        flipped[0] ^= 1;
        String path;
        try {
            path = verifies(keys, manifest, flipped) ? "true" : "false";
        } catch (SignatureException undecodable) {
            path = "throws";
        }
        writeSignature(signature, flipped);
        require("v4_signature_invalid".equals(sidecarStatus()),
                "p3 fixture (" + path + "): " + sidecarStatus());
        System.out.println("bad-signature p3 fixture verify path=" + path);
    }

    private static boolean verifies(KeyPair keys, byte[] manifest,
            byte[] signature) throws Exception {
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(keys.getPublic());
        verifier.update(manifest);
        return verifier.verify(signature);
    }

    private static void writeSignature(Path file, byte[] signature)
            throws Exception {
        Files.writeString(file, Base64.getEncoder().encodeToString(signature),
                StandardCharsets.US_ASCII);
    }

    private static String sidecarStatus() {
        return SMBRuntimeTargetSources.signedAlternatives(
                MemberSourceLeaf.class, MemberSourceLeaf.ID).status();
    }

    /** Writes a copy of the target with one extra method, as a performance mod would. */
    private static void makeCopy(Path gameJar, Path copyRoot) throws Exception {
        byte[] altered = ClassFile.of().transformClass(
                ClassFile.of().parse(readJar(gameJar)),
                ClassTransform.endHandler(builder -> builder.withMethod(
                        "performanceCopy", MethodTypeDesc.of(ConstantDescs.CD_void),
                        ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC,
                        method -> method.withCode(CodeBuilder::return_))));
        Path file = copyRoot.resolve(TARGET + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, altered);
    }

    private static void writeSidecar(Path moduleJar, String moduleId,
            List<String> hashes, PrivateKey key) throws Exception {
        StringBuilder list = new StringBuilder();
        for (String hash : hashes) {
            if (!list.isEmpty()) {
                list.append(',');
            }
            list.append('"').append(hash).append('"');
        }
        String json = "{\"schema\":\"" + SMBRuntimeTargetSources.MANIFEST_V4_SCHEMA
                + "\",\"moduleId\":\"" + moduleId
                + "\",\"moduleJarSha256\":\"" + sha256(Files.readAllBytes(moduleJar))
                + "\",\"targetClasses\":[{\"class\":\"" + TARGET
                + "\",\"sha256\":[" + list + "]}]}";
        byte[] manifest = json.getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(key);
        signer.update(manifest);
        Path directory = moduleJar.getParent();
        Files.write(directory.resolve(SMBRuntimeTargetSources.MANIFEST_V4),
                manifest);
        Files.writeString(directory.resolve(SMBRuntimeTargetSources.SIGNATURE_V4),
                Base64.getEncoder().encodeToString(signer.sign()),
                StandardCharsets.US_ASCII);
    }

    private static String descriptor(String moduleId, String modId,
            String entrypoint, boolean chainMember) {
        return new SMBRuntimeModuleDescriptorV2(moduleId, modId, "1.0.0",
                SMBRuntimeModuleDescriptorV2.PROTOCOL, entrypoint,
                SMBRuntimeModuleDescriptorV2.TRANSFORM,
                Set.of(SMBRuntimeMode.CLIENT),
                chainMember ? Set.of("fixture.sources",
                        SMBRuntimeModuleDescriptorV2.CHAIN_CAPABILITY)
                        : Set.of("fixture.sources"),
                Set.of(TARGET)).encode();
    }

    private static byte[] readJar(Path gameJar) throws Exception {
        try (ZipFile jar = new ZipFile(gameJar.toFile())) {
            ZipEntry entry = jar.getEntry(TARGET + ".class");
            require(entry != null, "fixture target missing from game JAR");
            try (InputStream stream = jar.getInputStream(entry)) {
                return stream.readAllBytes();
            }
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
