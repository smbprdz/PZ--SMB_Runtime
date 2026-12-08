package com.simbaproduz.smbruntime.signing;

import java.io.Console;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Enumeration;
import java.util.HexFormat;

public final class SMBRuntimeReleaseSigner {
    private static final int MAX_MANIFEST_BYTES = 65_536;
    private static final int MAX_SIGNATURE_TEXT_BYTES = 1_024;
    /**
     * Pack manifests are signed over this prefix followed by the manifest
     * bytes, so a pack signature never verifies as a Runtime core or module
     * manifest signature, and the reverse. Must equal the pack leaf's
     * {@code PackManifest.DOMAIN}.
     */
    static final String PACK_DOMAIN = "SMB-PACK-MANIFEST-V1\n";
    static final String PACK_ARGUMENT_PREFIX = "pack:";
    private static final String PACK_SCHEMA_MARK =
            "\"schema\":\"smb-pack-manifest-v1\"";
    /**
     * SMB Replay manifests (the Replay item outside the pack) get their own
     * prefix, so a Replay signature never verifies as a pack or Runtime one,
     * and the reverse. Must equal the Replay leaf's {@code ReplayManifest.DOMAIN}.
     */
    static final String REPLAY_DOMAIN = "SMB-REPLAY-MANIFEST-V1\n";
    static final String REPLAY_ARGUMENT_PREFIX = "replay:";
    private static final String REPLAY_SCHEMA_MARK =
            "\"schema\":\"smb-replay-manifest-v1\"";

    /** What a signature covers: the manifest alone, or a domain prefix and the manifest. */
    enum Domain {
        RUNTIME("runtime", "", ""),
        PACK("pack", PACK_DOMAIN, PACK_ARGUMENT_PREFIX),
        REPLAY("replay", REPLAY_DOMAIN, REPLAY_ARGUMENT_PREFIX);

        final String label;
        final String prefix;
        final String argumentPrefix;

        Domain(String label, String prefix, String argumentPrefix) {
            this.label = label;
            this.prefix = prefix;
            this.argumentPrefix = argumentPrefix;
        }

        static Domain ofLabel(String label) throws SignerFailure {
            for (Domain domain : values()) {
                if (domain.label.equals(label)) {
                    return domain;
                }
            }
            throw new SignerFailure("domain_invalid");
        }

        /** {@code pack:<path>} and {@code replay:<path>} name their domain; a bare path is a Runtime manifest. */
        static Domain ofArgument(String argument) {
            for (Domain domain : values()) {
                if (!domain.argumentPrefix.isEmpty() && argument.startsWith(domain.argumentPrefix)) {
                    return domain;
                }
            }
            return RUNTIME;
        }

        String path(String argument) {
            return argument.substring(argumentPrefix.length());
        }

        byte[] manifestBytes(byte[] message) {
            return Arrays.copyOfRange(message, prefix.length(), message.length);
        }
    }

    private SMBRuntimeReleaseSigner() {
    }

    public static void main(String[] arguments) {
        int exitCode = 0;
        try {
            run(arguments);
        } catch (SignerFailure failure) {
            System.err.println("SMB_RUNTIME_RELEASE_SIGNER_FAIL code="
                    + failure.code);
            exitCode = 2;
        } catch (Exception exception) {
            System.err.println("SMB_RUNTIME_RELEASE_SIGNER_FAIL code="
                    + "signer_operation_failed type="
                    + exception.getClass().getSimpleName());
            exitCode = 3;
        }
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static void run(String[] arguments) throws Exception {
        if (arguments.length == 0) {
            throw new SignerFailure("usage_invalid");
        }
        switch (arguments[0]) {
            case "inspect" -> inspect(arguments);
            case "sign" -> sign(arguments);
            case "sign-many" -> signMany(arguments);
            case "verify" -> verify(arguments, Domain.RUNTIME);
            case "verify-pack" -> verify(arguments, Domain.PACK);
            case "verify-replay" -> verify(arguments, Domain.REPLAY);
            default -> throw new SignerFailure("command_invalid");
        }
    }

    private static void inspect(String[] arguments) throws Exception {
        if (arguments.length != 5) {
            throw new SignerFailure("inspect_usage_invalid");
        }
        char[] password = readPassword();
        try {
            KeyMaterial material = loadKeyMaterial(Path.of(arguments[1]),
                    arguments[2], password);
            byte[] challenge = "SMB Runtime release key validation v1"
                    .getBytes(StandardCharsets.US_ASCII);
            byte[] signature = signDeterministically(material.privateKey,
                    material.publicKey, challenge);
            require(verifySignature(material.publicKey, challenge, signature),
                    "key_challenge_verification_failed");
            writePublicKey(Path.of(arguments[3]), material.publicKey);
            writeProof(Path.of(arguments[4]), proof(null, null,
                    material.publicKey, true, true));
            System.out.println("SMB_RUNTIME_RELEASE_KEY_VALID keySha256="
                    + sha256(material.publicKey.getEncoded()));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static void sign(String[] arguments) throws Exception {
        if (arguments.length != 7) {
            throw new SignerFailure("sign_usage_invalid");
        }
        Path manifestPath = Path.of(arguments[3]);
        byte[] manifest = signedMessage(readLimitedRegularFile(manifestPath,
                MAX_MANIFEST_BYTES, "manifest_invalid"), false);
        char[] password = readPassword();
        try {
            KeyMaterial material = loadKeyMaterial(Path.of(arguments[1]),
                    arguments[2], password);
            byte[] signature = signDeterministically(material.privateKey,
                    material.publicKey, manifest);
            require(verifySignature(material.publicKey, manifest, signature),
                    "signature_self_verification_failed");
            writeAscii(Path.of(arguments[4]),
                    Base64.getEncoder().encodeToString(signature) + "\n");
            writePublicKey(Path.of(arguments[5]), material.publicKey);
            writeProof(Path.of(arguments[6]), proof(manifest, signature,
                    material.publicKey, true, true));
            System.out.println("SMB_RUNTIME_RELEASE_SIGN_PASS manifestSha256="
                    + sha256(manifest) + " signatureSha256="
                    + sha256(signature) + " keySha256="
                    + sha256(material.publicKey.getEncoded()));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    /**
     * {@code sign-many keystore alias publicKeyOut proofOut manifest signature
     * [manifest signature ...]}: one password prompt for every manifest of a
     * release, so twin manifests are always signed by the same key in the
     * same ceremony. A manifest argument written {@code pack:<path>} is a
     * pack manifest and is signed with the pack domain prefix; one written
     * {@code replay:<path>} is a Replay manifest, signed with its own prefix.
     */
    private static void signMany(String[] arguments) throws Exception {
        int pairs = (arguments.length - 5) / 2;
        if (arguments.length < 7 || (arguments.length - 5) % 2 != 0
                || pairs > 8) {
            throw new SignerFailure("sign_many_usage_invalid");
        }
        byte[][] manifests = new byte[pairs][];
        Domain[] domains = new Domain[pairs];
        for (int index = 0; index < pairs; index++) {
            String argument = arguments[5 + index * 2];
            domains[index] = Domain.ofArgument(argument);
            byte[] manifest = readLimitedRegularFile(Path.of(domains[index]
                            .path(argument)), MAX_MANIFEST_BYTES,
                    "manifest_invalid");
            manifests[index] = signedMessage(manifest, domains[index]);
        }
        char[] password = readPassword();
        try {
            KeyMaterial material = loadKeyMaterial(Path.of(arguments[1]),
                    arguments[2], password);
            StringBuilder entries = new StringBuilder();
            for (int index = 0; index < pairs; index++) {
                byte[] signature = signDeterministically(material.privateKey,
                        material.publicKey, manifests[index]);
                require(verifySignature(material.publicKey, manifests[index],
                        signature), "signature_self_verification_failed");
                writeAscii(Path.of(arguments[6 + index * 2]),
                        Base64.getEncoder().encodeToString(signature) + "\n");
                if (index > 0) {
                    entries.append(',');
                }
                byte[] manifestBytes = domains[index]
                        .manifestBytes(manifests[index]);
                entries.append("{\"manifestSha256\":\"")
                        .append(sha256(manifestBytes))
                        .append("\",\"domain\":\"")
                        .append(domains[index].label)
                        .append("\",\"signatureSha256\":\"")
                        .append(sha256(signature)).append("\"}");
                System.out.println("SMB_RUNTIME_RELEASE_SIGN_PASS manifestSha256="
                        + sha256(manifestBytes) + " domain="
                        + domains[index].label
                        + " signatureSha256=" + sha256(signature));
            }
            writePublicKey(Path.of(arguments[3]), material.publicKey);
            writeProof(Path.of(arguments[4]),
                    "{\"schema\":\"smb-runtime-release-signing-proof-v2\","
                            + "\"pass\":true,\"publicKeySha256\":\""
                            + sha256(material.publicKey.getEncoded()) + "\","
                            + "\"deterministicPass\":true,"
                            + "\"immediateVerificationPass\":true,"
                            + "\"entries\":[" + entries + "]}");
            System.out.println("SMB_RUNTIME_RELEASE_SIGN_MANY_PASS count="
                    + pairs + " keySha256="
                    + sha256(material.publicKey.getEncoded()));
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static void verify(String[] arguments, Domain domain)
            throws Exception {
        if (arguments.length != 4) {
            throw new SignerFailure("verify_usage_invalid");
        }
        PublicKey publicKey = readPublicKey(Path.of(arguments[1]));
        byte[] manifest = signedMessage(readLimitedRegularFile(
                Path.of(arguments[2]), MAX_MANIFEST_BYTES,
                "manifest_invalid"), domain);
        byte[] signatureText = readLimitedRegularFile(Path.of(arguments[3]),
                MAX_SIGNATURE_TEXT_BYTES, "signature_invalid");
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(
                    new String(signatureText, StandardCharsets.US_ASCII).trim());
        } catch (IllegalArgumentException exception) {
            throw new SignerFailure("signature_encoding_invalid");
        }
        require(signature.length == 64, "signature_length_invalid");
        require(verifySignature(publicKey, manifest, signature),
                "signature_verification_failed");
        byte[] manifestBytes = domain.manifestBytes(manifest);
        System.out.println("SMB_RUNTIME_RELEASE_VERIFY_PASS manifestSha256="
                + sha256(manifestBytes) + " domain="
                + domain.label
                + " signatureSha256=" + sha256(signature)
                + " keySha256=" + sha256(publicKey.getEncoded()));
    }

    static KeyMaterial loadKeyMaterial(Path keyStorePath, String alias,
            char[] password) throws Exception {
        require(alias != null && alias.matches("[A-Za-z0-9._-]{1,64}"),
                "alias_invalid");
        require(password != null && password.length >= 12,
                "password_policy_failed");
        requireSafeRegularFile(keyStorePath, "keystore_invalid");
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(keyStorePath)) {
            keyStore.load(input, password);
        }
        Enumeration<String> aliases = keyStore.aliases();
        require(aliases.hasMoreElements(), "keystore_empty");
        String onlyAlias = aliases.nextElement();
        require(!aliases.hasMoreElements() && alias.equals(onlyAlias),
                "keystore_alias_surface_invalid");
        KeyStore.Entry entry = keyStore.getEntry(alias,
                new KeyStore.PasswordProtection(password));
        require(entry instanceof KeyStore.PrivateKeyEntry,
                "private_key_entry_missing");
        KeyStore.PrivateKeyEntry privateEntry =
                (KeyStore.PrivateKeyEntry) entry;
        PrivateKey privateKey = privateEntry.getPrivateKey();
        Certificate certificate = privateEntry.getCertificate();
        require(privateKey != null && certificate != null,
                "key_material_missing");
        PublicKey publicKey = certificate.getPublicKey();
        require(isEd25519(privateKey.getAlgorithm())
                && isEd25519(publicKey.getAlgorithm()),
                "key_algorithm_invalid");
        require(publicKey.getEncoded() != null
                && publicKey.getEncoded().length == 44,
                "public_key_encoding_invalid");
        return new KeyMaterial(privateKey, publicKey);
    }

    static byte[] signDeterministically(PrivateKey privateKey,
            PublicKey publicKey, byte[] message) throws Exception {
        byte[] first = signOnce(privateKey, message);
        byte[] second = signOnce(privateKey, message);
        require(first.length == 64 && Arrays.equals(first, second),
                "signature_not_deterministic");
        require(verifySignature(publicKey, message, first),
                "signature_self_verification_failed");
        return first;
    }

    static boolean verifySignature(PublicKey publicKey, byte[] message,
            byte[] signatureBytes) throws Exception {
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(publicKey);
        verifier.update(message);
        return verifier.verify(signatureBytes);
    }

    static PublicKey readPublicKey(Path path) throws Exception {
        byte[] encodedText = readLimitedRegularFile(path, 1_024,
                "public_key_invalid");
        byte[] encoded;
        try {
            encoded = Base64.getDecoder().decode(
                    new String(encodedText, StandardCharsets.US_ASCII).trim());
        } catch (IllegalArgumentException exception) {
            throw new SignerFailure("public_key_encoding_invalid");
        }
        require(encoded.length == 44, "public_key_length_invalid");
        return KeyFactory.getInstance("Ed25519").generatePublic(
                new X509EncodedKeySpec(encoded));
    }

    /** Shortcut kept for the pack and Runtime callers: {@code pack} picks the pack domain. */
    static byte[] signedMessage(byte[] manifest, boolean pack)
            throws Exception {
        return signedMessage(manifest, pack ? Domain.PACK : Domain.RUNTIME);
    }

    /**
     * The exact bytes a signature covers. A pack manifest must declare the
     * pack schema and gets the pack prefix, a Replay manifest must declare
     * the Replay schema and gets the Replay prefix, and a Runtime manifest
     * must declare neither, so one kind is never signed as another by mistake.
     */
    static byte[] signedMessage(byte[] manifest, Domain domain)
            throws Exception {
        String text = new String(manifest, StandardCharsets.UTF_8).replace(" ", "");
        boolean declaresPack = text.contains(PACK_SCHEMA_MARK);
        boolean declaresReplay = text.contains(REPLAY_SCHEMA_MARK);
        require(declaresPack == (domain == Domain.PACK), domain == Domain.PACK
                ? "pack_manifest_schema_missing"
                : "pack_manifest_requires_pack_domain");
        require(declaresReplay == (domain == Domain.REPLAY), domain == Domain.REPLAY
                ? "replay_manifest_schema_missing"
                : "replay_manifest_requires_replay_domain");
        if (domain == Domain.RUNTIME) {
            return manifest;
        }
        byte[] prefix = domain.prefix.getBytes(StandardCharsets.US_ASCII);
        byte[] message = Arrays.copyOf(prefix, prefix.length + manifest.length);
        System.arraycopy(manifest, 0, message, prefix.length, manifest.length);
        return message;
    }

    static String sha256(byte[] value) throws Exception {
        return HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value));
    }

    private static byte[] signOnce(PrivateKey privateKey, byte[] message)
            throws Exception {
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(privateKey);
        signer.update(message);
        return signer.sign();
    }

    private static char[] readPassword() throws SignerFailure {
        Console console = System.console();
        require(console != null, "interactive_console_required");
        char[] password = console.readPassword(
                "SMB Runtime release PKCS12 password: ");
        require(password != null && password.length >= 12,
                "password_policy_failed");
        return password;
    }

    private static void writePublicKey(Path output, PublicKey publicKey)
            throws Exception {
        writeAscii(output, Base64.getEncoder().encodeToString(
                publicKey.getEncoded()) + "\n");
    }

    private static void writeProof(Path output, String json)
            throws Exception {
        writeAscii(output, json + "\n");
    }

    private static String proof(byte[] manifest, byte[] signature,
            PublicKey publicKey, boolean deterministic,
            boolean immediateVerification) throws Exception {
        String manifestHash = manifest == null ? "" : sha256(manifest);
        String signatureHash = signature == null ? "" : sha256(signature);
        return "{\"schema\":\"smb-runtime-release-signing-proof-v1\","
                + "\"pass\":true,\"publicKeySha256\":\""
                + sha256(publicKey.getEncoded()) + "\","
                + "\"manifestSha256\":\"" + manifestHash + "\","
                + "\"signatureSha256\":\"" + signatureHash + "\","
                + "\"deterministicPass\":" + deterministic + ","
                + "\"immediateVerificationPass\":"
                + immediateVerification + "}";
    }

    private static byte[] readLimitedRegularFile(Path path, int limit,
            String code) throws Exception {
        requireSafeRegularFile(path, code);
        long size = Files.size(path);
        require(size > 0 && size <= limit, code);
        return Files.readAllBytes(path);
    }

    private static void requireSafeRegularFile(Path path, String code)
            throws Exception {
        Path absolute = path.toAbsolutePath().normalize();
        require(Files.isRegularFile(absolute, LinkOption.NOFOLLOW_LINKS)
                && !Files.isSymbolicLink(absolute), code);
        try {
            Object reparse = Files.getAttribute(absolute,
                    "dos:reparsePoint", LinkOption.NOFOLLOW_LINKS);
            require(!Boolean.TRUE.equals(reparse), code);
        } catch (UnsupportedOperationException
                | IllegalArgumentException ignored) {
        }
    }

    private static void writeAscii(Path output, String value)
            throws Exception {
        Path absolute = output.toAbsolutePath().normalize();
        Path parent = absolute.getParent();
        require(parent != null, "output_parent_invalid");
        Files.createDirectories(parent);
        if (Files.exists(absolute, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(absolute, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isSymbolicLink(absolute),
                    "output_path_invalid");
        }
        Path temporary = Files.createTempFile(parent,
                absolute.getFileName().toString() + ".", ".tmp");
        try {
            Files.writeString(temporary, value, StandardCharsets.US_ASCII);
            try {
                Files.move(temporary, absolute,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, absolute,
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static boolean isEd25519(String algorithm) {
        return "Ed25519".equalsIgnoreCase(algorithm)
                || "EdDSA".equalsIgnoreCase(algorithm);
    }

    private static void require(boolean condition, String code)
            throws SignerFailure {
        if (!condition) {
            throw new SignerFailure(code);
        }
    }

    static final class KeyMaterial {
        final PrivateKey privateKey;
        final PublicKey publicKey;

        KeyMaterial(PrivateKey privateKey, PublicKey publicKey) {
            this.privateKey = privateKey;
            this.publicKey = publicKey;
        }
    }

    private static final class SignerFailure extends Exception {
        private static final long serialVersionUID = 1L;
        private final String code;

        SignerFailure(String code) {
            super(code);
            this.code = code;
        }
    }
}
