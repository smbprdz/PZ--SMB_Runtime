package com.simbaproduz.smbruntime.signing;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;

/**
 * Test-only adapter for kit bundles signed with an ephemeral key that lives
 * in a temporary PKCS12 for one bundle build. Never used with the release
 * key: the release ceremony keeps its interactive password prompt.
 *
 * <ul>
 * <li>{@code pubkey keystore alias passwordFile out}</li>
 * <li>{@code sign keystore alias passwordFile manifest signatureOut runtime|pack|replay}</li>
 * </ul>
 */
public final class SMBRuntimeKitSignerAdapter {
    private SMBRuntimeKitSignerAdapter() {
    }

    public static void main(String[] arguments) throws Exception {
        char[] password = Files.readString(Path.of(arguments[3]),
                StandardCharsets.US_ASCII).trim().toCharArray();
        try {
            SMBRuntimeReleaseSigner.KeyMaterial material =
                    SMBRuntimeReleaseSigner.loadKeyMaterial(
                            Path.of(arguments[1]), arguments[2], password);
            switch (arguments[0]) {
                case "pubkey" -> {
                    Files.writeString(Path.of(arguments[4]),
                            Base64.getEncoder().encodeToString(
                                    material.publicKey.getEncoded()) + "\n",
                            StandardCharsets.US_ASCII);
                    System.out.println("SMB_RUNTIME_KIT_PUBKEY_PASS keySha256="
                            + SMBRuntimeReleaseSigner.sha256(
                                    material.publicKey.getEncoded()));
                }
                case "sign" -> {
                    SMBRuntimeReleaseSigner.Domain domain =
                            SMBRuntimeReleaseSigner.Domain.ofLabel(arguments[6]);
                    byte[] manifest = Files.readAllBytes(Path.of(arguments[4]));
                    byte[] message = SMBRuntimeReleaseSigner.signedMessage(
                            manifest, domain);
                    byte[] signature = SMBRuntimeReleaseSigner
                            .signDeterministically(material.privateKey,
                                    material.publicKey, message);
                    Files.writeString(Path.of(arguments[5]),
                            Base64.getEncoder().encodeToString(signature)
                                    + "\n", StandardCharsets.US_ASCII);
                    System.out.println("SMB_RUNTIME_KIT_SIGN_PASS domain="
                            + arguments[6] + " manifestSha256="
                            + SMBRuntimeReleaseSigner.sha256(manifest)
                            + " signatureSha256="
                            + SMBRuntimeReleaseSigner.sha256(signature));
                }
                default -> throw new IllegalArgumentException("command");
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }
}
