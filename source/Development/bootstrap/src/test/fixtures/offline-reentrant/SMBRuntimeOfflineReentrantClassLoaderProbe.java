import java.net.URL;

/** Assertions executed inside the disposable JVM configured with the official loader. */
public final class SMBRuntimeOfflineReentrantClassLoaderProbe {
    private SMBRuntimeOfflineReentrantClassLoaderProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2) {
            throw new IllegalArgumentException("usage: game-jar safe-module-jar");
        }
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        if (loader != SMBRuntimeOfflineReentrantClassLoaderProbe.class.getClassLoader()) {
            throw new IllegalStateException("probe did not use configured system loader");
        }
        require("rejected".equals(System.getProperty("smb.fixture.v2.attack")),
                "protocol-2 hostile leaf was not rejected");
        require("active".equals(System.getProperty("smb.fixture.safe.activation")),
                "safe sibling was not activated");
        require(System.getProperty("smb.fixture.target.v2.initialized") == null,
                "protocol-2 target initialized");

        Class<?> common = Class.forName("zombie.fixture.CommonGameClass", false, loader);
        Class<?> entrypoint = Class.forName(
                "com.simbaproduz.fixture.reentrant.Protocol2SafeLeaf", false, loader);
        URL expectedGame = java.nio.file.Path.of(arguments[0]).toRealPath().toUri().toURL();
        URL expectedModule = java.nio.file.Path.of(arguments[1]).toRealPath().toUri().toURL();
        require(expectedGame.equals(common.getProtectionDomain().getCodeSource().getLocation()),
                "common game class code source drifted");
        require(expectedModule.equals(entrypoint.getProtectionDomain().getCodeSource().getLocation()),
                "safe entrypoint code source drifted");
        System.out.println("SMB_RUNTIME_OFFLINE_REENTRANT_CLASSLOADER_PROBE_PASS"
                + " loader=" + loader.getClass().getName());
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
