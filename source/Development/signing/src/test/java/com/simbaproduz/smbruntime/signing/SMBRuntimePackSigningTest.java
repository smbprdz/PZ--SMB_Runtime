package com.simbaproduz.smbruntime.signing;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Pack manifest signing: the domain prefix is applied only to pack
 * manifests, a pack signature never verifies as a Runtime one and the
 * reverse. usage: SMBRuntimePackSigningTest &lt;work dir&gt;
 */
public final class SMBRuntimePackSigningTest {
    private static final List<String> RESULTS = new ArrayList<>();
    private static int failures;

    private SMBRuntimePackSigningTest() {
    }

    public static void main(String[] arguments) throws Exception {
        Path work = Path.of(arguments[0]).toAbsolutePath();
        Files.createDirectories(work);
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] pack = ("{\"schema\":\"smb-pack-manifest-v1\","
                + "\"productId\":\"com.simbaproduz.smb-pack3d\"}")
                .getBytes(StandardCharsets.UTF_8);
        byte[] core = ("{\"schema\":\"smb-runtime-core-manifest-v2\","
                + "\"coreVersion\":\"0.6.3\"}").getBytes(StandardCharsets.UTF_8);

        byte[] packMessage = SMBRuntimeReleaseSigner.signedMessage(pack, true);
        byte[] packSignature = SMBRuntimeReleaseSigner.signDeterministically(
                keys.getPrivate(), keys.getPublic(), packMessage);
        check("pack_assinado_com_dominio", true, verifyRaw(keys,
                concat(SMBRuntimeReleaseSigner.PACK_DOMAIN
                        .getBytes(StandardCharsets.US_ASCII), pack), packSignature));
        check("pack_nao_vale_sem_dominio", false, verifyRaw(keys, pack, packSignature));
        check("pack_sem_dominio_recusado", "pack_manifest_requires_pack_domain",
                failureOf(() -> SMBRuntimeReleaseSigner.signedMessage(pack, false)));
        check("runtime_com_dominio_recusado", "pack_manifest_schema_missing",
                failureOf(() -> SMBRuntimeReleaseSigner.signedMessage(core, true)));
        byte[] coreSignature = SMBRuntimeReleaseSigner.signDeterministically(
                keys.getPrivate(), keys.getPublic(),
                SMBRuntimeReleaseSigner.signedMessage(core, false));
        check("runtime_nao_vale_como_pack", false, verifyRaw(keys,
                concat(SMBRuntimeReleaseSigner.PACK_DOMAIN
                        .getBytes(StandardCharsets.US_ASCII), core), coreSignature));

        // Replay item manifest: its own prefix, never valid as a pack or Runtime signature.
        byte[] replay = ("{\"schema\":\"smb-replay-manifest-v1\","
                + "\"modId\":\"SMB_Replay\"}").getBytes(StandardCharsets.UTF_8);
        SMBRuntimeReleaseSigner.Domain replayDomain = SMBRuntimeReleaseSigner.Domain.REPLAY;
        byte[] replaySignature = SMBRuntimeReleaseSigner.signDeterministically(
                keys.getPrivate(), keys.getPublic(),
                SMBRuntimeReleaseSigner.signedMessage(replay, replayDomain));
        check("replay_assinado_com_dominio", true, verifyRaw(keys,
                concat(SMBRuntimeReleaseSigner.REPLAY_DOMAIN
                        .getBytes(StandardCharsets.US_ASCII), replay), replaySignature));
        check("replay_nao_vale_sem_dominio", false, verifyRaw(keys, replay, replaySignature));
        check("replay_nao_vale_como_pack", false, verifyRaw(keys,
                concat(SMBRuntimeReleaseSigner.PACK_DOMAIN
                        .getBytes(StandardCharsets.US_ASCII), replay), replaySignature));
        check("pack_nao_vale_como_replay", false, verifyRaw(keys,
                concat(SMBRuntimeReleaseSigner.REPLAY_DOMAIN
                        .getBytes(StandardCharsets.US_ASCII), pack), packSignature));
        check("replay_sem_dominio_recusado", "replay_manifest_requires_replay_domain",
                failureOf(() -> SMBRuntimeReleaseSigner.signedMessage(replay, false)));
        check("replay_no_dominio_pack_recusado", "pack_manifest_schema_missing",
                failureOf(() -> SMBRuntimeReleaseSigner.signedMessage(replay, true)));
        check("runtime_no_dominio_replay_recusado", "replay_manifest_schema_missing",
                failureOf(() -> SMBRuntimeReleaseSigner.signedMessage(core, replayDomain)));
        check("pack_no_dominio_replay_recusado", "pack_manifest_requires_pack_domain",
                failureOf(() -> SMBRuntimeReleaseSigner.signedMessage(pack, replayDomain)));
        check("argumento_replay", "replay", SMBRuntimeReleaseSigner.Domain.ofArgument("replay:x.json").label);
        check("argumento_pack", "pack", SMBRuntimeReleaseSigner.Domain.ofArgument("pack:x.json").label);
        check("argumento_runtime", "runtime", SMBRuntimeReleaseSigner.Domain.ofArgument("x.json").label);
        check("dominio_desconhecido_recusado", "domain_invalid",
                failureOf(() -> SMBRuntimeReleaseSigner.Domain.ofLabel("outro")));

        Path publicKey = work.resolve("public-key.x509.b64");
        Path manifest = work.resolve("pack-manifest.json");
        Path signature = work.resolve("pack-manifest.sig");
        Files.writeString(publicKey, Base64.getEncoder().encodeToString(
                keys.getPublic().getEncoded()) + "\n", StandardCharsets.US_ASCII);
        Files.write(manifest, pack);
        Files.writeString(signature, Base64.getEncoder().encodeToString(
                packSignature) + "\n", StandardCharsets.US_ASCII);
        System.out.println("SMB_PACK_SIGNING_FILES " + publicKey + " " + manifest + " " + signature);

        for (String line : RESULTS) {
            System.out.println(line);
        }
        if (failures != 0) {
            System.out.println("SMB_RUNTIME_PACK_SIGNING_FAIL failures=" + failures);
            System.exit(1);
        }
        System.out.println("SMB_RUNTIME_PACK_SIGNING_PASS cases=" + RESULTS.size());
    }

    interface Action {
        Object run() throws Exception;
    }

    private static String failureOf(Action action) {
        try {
            action.run();
            return "no_failure";
        } catch (Exception exception) {
            return exception.getMessage();
        }
    }

    private static boolean verifyRaw(KeyPair keys, byte[] message, byte[] signature)
            throws Exception {
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(keys.getPublic());
        verifier.update(message);
        return verifier.verify(signature);
    }

    private static byte[] concat(byte[] left, byte[] right) {
        byte[] result = new byte[left.length + right.length];
        System.arraycopy(left, 0, result, 0, left.length);
        System.arraycopy(right, 0, result, left.length, right.length);
        return result;
    }

    private static void check(String name, Object expected, Object actual) {
        boolean pass = expected.equals(actual);
        if (!pass) {
            failures++;
        }
        RESULTS.add(String.format("%-30s %s expected=%s actual=%s", name,
                pass ? "PASS" : "FAIL", expected, actual));
    }
}
