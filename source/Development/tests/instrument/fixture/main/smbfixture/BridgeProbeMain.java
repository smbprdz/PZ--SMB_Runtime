package smbfixture;

import java.net.URL;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Stand-in for the game main class in the bridge suite. Besides the bridge
 * status, it loads, without initializing, the game classes the Runtime and
 * the fixture leaf transform, and prints their signers next to the signers
 * of an untouched class of the same package.
 */
public final class BridgeProbeMain {
    private BridgeProbeMain() {
    }

    public static void main(String[] arguments) throws Exception {
        String env = System.getenv("SMB_RUNTIME_INSTRUMENT_BRIDGE");
        String core = "absent";
        String gameJar = System.getProperty("smb.runtime.gameJar", "");
        ClassLoader system = ClassLoader.getSystemClassLoader();
        try {
            Class<?> type = Class.forName("zombie.core.Core", false, system);
            CodeSource source = type.getProtectionDomain().getCodeSource();
            URL location = source == null ? null : source.getLocation();
            if (location == null) {
                core = "no_code_source";
            } else if (!gameJar.isEmpty() && Path.of(location.toURI())
                    .toAbsolutePath().normalize().equals(
                            Path.of(gameJar).toAbsolutePath().normalize())) {
                core = "game_jar";
            } else {
                core = "other:" + location;
            }
        } catch (ClassNotFoundException exception) {
            core = "absent";
        }
        System.out.println("SMB_BRIDGE_PROBE env=" + (env == null ? "" : env)
                + " core=" + core
                + " loader=" + system.getClass().getName());
        if ("absent".equals(core)) {
            return;
        }
        String reference = signers(system, "zombie.Lua.LuaManager");
        System.out.println("SMB_ROUTE_PROBE class=zombie.Lua.LuaManager signer="
                + reference);
        probe(system, "zombie.Lua.LuaManager$Exposer", reference, null);
        String uiReference = signers(system, "zombie.ui.UIManager");
        probe(system, "zombie.ui.Clock", uiReference, "SMB_FIXTURE_MARK",
                "SMB_FIXTURE_ALT_SOURCE");
        probe(system, "zombie.ui.ObjectTooltip", uiReference, "SMB_FIXTURE_EAGER");
        // Revisao 3 (A1): one more zombie.ui class only when a case asks.
        String extra = System.getProperty("smb.fixture.extraProbe", "");
        int colon = extra.indexOf(':');
        if (colon > 0) {
            probe(system, extra.substring(0, colon), uiReference,
                    extra.substring(colon + 1));
        }
    }

    private static void probe(ClassLoader loader, String name,
            String reference, String markField) {
        probe(loader, name, reference, markField, null);
    }

    private static void probe(ClassLoader loader, String name,
            String reference, String markField, String altField) {
        String signer;
        String mark = "n/a";
        String alt = null;
        try {
            Class<?> type = Class.forName(name, false, loader);
            signer = signer(type);
            if (markField != null) {
                mark = hasField(type, markField) ? "present" : "absent";
            }
            if (altField != null) {
                alt = hasField(type, altField) ? "present" : "absent";
            }
        } catch (Throwable throwable) {
            System.out.println("SMB_ROUTE_PROBE class=" + name + " error="
                    + throwable.getClass().getName() + ":"
                    + throwable.getMessage());
            return;
        }
        System.out.println("SMB_ROUTE_PROBE class=" + name + " signer=" + signer
                + " sameAsPackage=" + signer.equals(reference)
                + " mark=" + mark + (alt == null ? "" : " alt=" + alt));
    }

    private static boolean hasField(Class<?> type, String name) {
        return Arrays.stream(type.getDeclaredFields())
                .anyMatch(field -> field.getName().equals(name));
    }

    private static String signers(ClassLoader loader, String name) {
        try {
            return signer(Class.forName(name, false, loader));
        } catch (Throwable throwable) {
            return "error:" + throwable.getClass().getName();
        }
    }

    private static String signer(Class<?> type) throws Exception {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        CodeSigner[] signers = source == null ? null : source.getCodeSigners();
        if (signers == null || signers.length == 0) {
            return "none";
        }
        byte[] encoded = signers[0].getSignerCertPath().getCertificates()
                .getFirst().getEncoded();
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(encoded))
                .substring(0, 16);
    }
}
