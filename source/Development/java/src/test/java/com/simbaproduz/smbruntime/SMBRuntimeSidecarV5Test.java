package com.simbaproduz.smbruntime;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/**
 * The v5 sidecar as the running core reads it, next to the leaf JAR given as
 * argument (whose class {@code args[1]} is the leaf entry point). Compiled
 * against the 0.7.9 core but called by reflection, so the same class proves
 * on the 0.7.8 core (argument {@code old}) that a v5 changes nothing there.
 * The key is generated in memory and put into the bootstrap trust stand-in.
 */
public final class SMBRuntimeSidecarV5Test {
    private static final String TARGET_A = "zombie/fixture/Target";
    private static final String TARGET_B = "zombie/fixture/Other";
    private static int checks;

    private SMBRuntimeSidecarV5Test() {
    }

    public static void main(String[] args) throws Exception {
        boolean old = "old".equals(args[0]);
        Class<?> leaf = Class.forName(args[1]);
        String moduleId = (String) leaf.getField("ID").get(null);
        Path jar = Path.of(leaf.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path directory = jar.getParent();
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Field anchor = Class.forName(
                "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeBootstrapTrust")
                .getDeclaredField("RELEASE_PUBLIC_KEY_X509_BASE64");
        anchor.setAccessible(true);
        anchor.set(null, Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));
        String jarHash = sha256(Files.readAllBytes(jar));
        String a = "A".repeat(64);
        String b = "B".repeat(64);
        String v4 = manifest("v4", moduleId, jarHash,
                entry(TARGET_A, a, null) + "," + entry(TARGET_B, b, null));
        String v5 = manifest("v5", moduleId, jarHash,
                entry(TARGET_A, a, "true") + "," + entry(TARGET_B, b, null));

        clean(directory);
        write(directory, "v4", v4, keys.getPrivate());
        Object v4Only = alternatives(leaf, moduleId);
        require("signed".equals(status(v4Only)), "v4 alone: " + status(v4Only));

        write(directory, "v5", v5, keys.getPrivate());
        Object both = alternatives(leaf, moduleId);
        if (old) {
            require("signed".equals(status(both))
                            && byClass(both).equals(byClass(v4Only)),
                    "the 0.7.8 core reads a v5: " + status(both));
            System.out.println("SMB_RUNTIME_SIDECAR_V5_OLD_CORE_IGNORES_PASS checks=" + checks);
            return;
        }
        require("signed_v5".equals(status(both)) && structural(both, TARGET_A)
                        && !structural(both, TARGET_B)
                        && byClass(both).equals(byClass(v4Only)),
                "v4 plus v5: " + status(both));

        write(directory, "v5", manifest("v5", moduleId, jarHash,
                entry(TARGET_A, a, "true")), keys.getPrivate());
        require("v5_v4_mismatch".equals(status(alternatives(leaf, moduleId))),
                "a v5 with fewer classes was accepted");
        write(directory, "v5", manifest("v5", moduleId, jarHash,
                entry(TARGET_A, a + "\",\"" + b, "true") + "," + entry(TARGET_B, b, null)),
                keys.getPrivate());
        require("v5_v4_mismatch".equals(status(alternatives(leaf, moduleId))),
                "a v5 with another digest list was accepted");
        write(directory, "v5", manifest("v5", "com.simbaproduz.fixture.other", jarHash,
                entry(TARGET_A, a, "true") + "," + entry(TARGET_B, b, null)),
                keys.getPrivate());
        require("v5_module_mismatch".equals(status(alternatives(leaf, moduleId))),
                "a v5 naming another module was accepted");
        write(directory, "v5", manifest("v5", moduleId, "C".repeat(64),
                entry(TARGET_A, a, "true") + "," + entry(TARGET_B, b, null)),
                keys.getPrivate());
        require("v5_module_jar_mismatch".equals(status(alternatives(leaf, moduleId))),
                "a v5 naming another JAR was accepted");
        write(directory, "v5", manifest("v5", moduleId, jarHash,
                entry(TARGET_A, a, "\"yes\"") + "," + entry(TARGET_B, b, null)),
                keys.getPrivate());
        require("v5_target_classes_invalid".equals(status(alternatives(leaf, moduleId))),
                "a non-boolean structural mark was accepted");
        write(directory, "v5", manifest("v5", moduleId, jarHash,
                entry(TARGET_A, a, "true").replace("}", ",\"extra\":1}") + ","
                        + entry(TARGET_B, b, null)), keys.getPrivate());
        require("v5_target_classes_invalid".equals(status(alternatives(leaf, moduleId))),
                "a v5 entry with an unknown key was accepted");
        write(directory, "v5", v5, keys.getPrivate());
        Files.writeString(directory.resolve(SMBRuntimeTargetSources.SIGNATURE_V5),
                Base64.getEncoder().encodeToString(new byte[64]), StandardCharsets.US_ASCII);
        require("v5_signature_invalid".equals(status(alternatives(leaf, moduleId))),
                "a badly signed v5 was accepted");
        Files.delete(directory.resolve(SMBRuntimeTargetSources.SIGNATURE_V5));
        require("v5_incomplete".equals(status(alternatives(leaf, moduleId))),
                "a v5 without signature was accepted");
        clean(directory);
        write(directory, "v5", v5, keys.getPrivate());
        require("v5_without_valid_v4".equals(status(alternatives(leaf, moduleId))),
                "a v5 without v4 was accepted");
        write(directory, "v4", v4, keys.getPrivate());
        Files.writeString(directory.resolve(SMBRuntimeTargetSources.SIGNATURE_V4),
                Base64.getEncoder().encodeToString(new byte[64]), StandardCharsets.US_ASCII);
        require("v5_without_valid_v4".equals(status(alternatives(leaf, moduleId))),
                "a v5 next to a badly signed v4 was accepted");
        clean(directory);
        System.out.println("SMB_RUNTIME_SIDECAR_V5_PASS checks=" + checks);
    }

    private static Object alternatives(Class<?> leaf, String moduleId) throws Exception {
        Method method = SMBRuntimeTargetSources.class.getDeclaredMethod(
                "signedAlternatives", Class.class, String.class);
        method.setAccessible(true);
        return method.invoke(null, leaf, moduleId);
    }

    private static String status(Object alternatives) throws Exception {
        Method method = alternatives.getClass().getDeclaredMethod("status");
        method.setAccessible(true);
        return (String) method.invoke(alternatives);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Set<String>> byClass(Object alternatives) throws Exception {
        Method method = alternatives.getClass().getDeclaredMethod("byClass");
        method.setAccessible(true);
        return (Map<String, Set<String>>) method.invoke(alternatives);
    }

    private static boolean structural(Object alternatives, String target) throws Exception {
        Method method = alternatives.getClass().getDeclaredMethod("structural", String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(alternatives, target);
    }

    private static String entry(String target, String hashes, String structural) {
        return "{\"class\":\"" + target + "\",\"sha256\":[\"" + hashes + "\"]"
                + (structural == null ? "" : ",\"structural\":" + structural) + "}";
    }

    private static String manifest(String version, String moduleId, String jarHash,
            String entries) {
        return "{\"schema\":\"smb-runtime-module-manifest-" + version
                + "\",\"moduleId\":\"" + moduleId + "\",\"moduleJarSha256\":\""
                + jarHash + "\",\"targetClasses\":[" + entries + "]}";
    }

    private static void write(Path directory, String version, String json, PrivateKey key)
            throws Exception {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(key);
        signer.update(bytes);
        Files.write(directory.resolve("module-manifest-" + version + ".json"), bytes);
        Files.writeString(directory.resolve("module-manifest-" + version + ".sig"),
                Base64.getEncoder().encodeToString(signer.sign()), StandardCharsets.US_ASCII);
    }

    private static void clean(Path directory) throws Exception {
        for (String name : new String[] {"v4.json", "v4.sig", "v5.json", "v5.sig"}) {
            Files.deleteIfExists(directory.resolve("module-manifest-" + name));
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().withUpperCase().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void require(boolean condition, String message) {
        checks++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
