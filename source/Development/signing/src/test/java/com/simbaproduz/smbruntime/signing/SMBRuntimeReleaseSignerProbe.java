package com.simbaproduz.smbruntime.signing;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;

public final class SMBRuntimeReleaseSignerProbe {
    private static final String FIXTURE_PASSWORD =
            "fixture-password-only-42";

    private SMBRuntimeReleaseSignerProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 4) {
            throw new IllegalArgumentException(
                    "usage: keystore alias manifest output-root");
        }
        Path keyStore = Path.of(arguments[0]);
        String alias = arguments[1];
        Path manifestPath = Path.of(arguments[2]);
        Path outputRoot = Path.of(arguments[3]);
        Files.createDirectories(outputRoot);
        byte[] manifest = Files.readAllBytes(manifestPath);
        char[] password = FIXTURE_PASSWORD.toCharArray();
        try {
            SMBRuntimeReleaseSigner.KeyMaterial material =
                    SMBRuntimeReleaseSigner.loadKeyMaterial(keyStore, alias,
                            password);
            byte[] first = SMBRuntimeReleaseSigner.signDeterministically(
                    material.privateKey, material.publicKey, manifest);
            byte[] second = SMBRuntimeReleaseSigner.signDeterministically(
                    material.privateKey, material.publicKey, manifest);
            if (!Arrays.equals(first, second)) {
                throw new IllegalStateException("signature changed");
            }
            byte[] tampered = Arrays.copyOf(manifest, manifest.length + 1);
            tampered[tampered.length - 1] = 1;
            if (SMBRuntimeReleaseSigner.verifySignature(material.publicKey,
                    tampered, first)) {
                throw new IllegalStateException("tamper accepted");
            }
            Path signaturePath = outputRoot.resolve("core-manifest.sig");
            Path publicKeyPath = outputRoot.resolve(
                    "release-public-key.x509.b64");
            Files.writeString(signaturePath,
                    Base64.getEncoder().encodeToString(first) + "\n",
                    StandardCharsets.US_ASCII);
            Files.writeString(publicKeyPath,
                    Base64.getEncoder().encodeToString(
                            material.publicKey.getEncoded()) + "\n",
                    StandardCharsets.US_ASCII);
            if (!SMBRuntimeReleaseSigner.verifySignature(
                    SMBRuntimeReleaseSigner.readPublicKey(publicKeyPath),
                    manifest, Base64.getDecoder().decode(
                            Files.readString(signaturePath,
                                    StandardCharsets.US_ASCII).trim()))) {
                throw new IllegalStateException("persisted signature invalid");
            }
            System.out.println("SMB_RUNTIME_RELEASE_SIGNER_PROBE_PASS "
                    + "manifestSha256="
                    + SMBRuntimeReleaseSigner.sha256(manifest)
                    + " signatureSha256="
                    + SMBRuntimeReleaseSigner.sha256(first)
                    + " keySha256="
                    + SMBRuntimeReleaseSigner.sha256(
                            material.publicKey.getEncoded()));
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
