package com.simbaproduz.smbruntime.bootstrap;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

public final class SMBRuntimeBootstrapTwinManifestSmoke {
    private static final String BOOTSTRAP =
            "com.simbaproduz.smbruntime.bootstrap.SMBRuntimeBootstrap";

    private SMBRuntimeBootstrapTwinManifestSmoke() {
    }

    /**
     * {@code core-manifest module-root expected-result expected-value
     * [game-status game-build game-sha256]}. Without the game triple the
     * v1 core manifest's single profile is the certified game.
     */
    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 4 && arguments.length != 7) {
            throw new IllegalArgumentException(
                    "usage: core-manifest module-root expected-result expected-value [game-status game-build game-sha256]");
        }
        Class<?> bootstrapType = Class.forName(BOOTSTRAP);
        Class<?> coreManifestType = Class.forName(BOOTSTRAP + "$CoreManifest");
        Class<?> gameSelectionType = Class.forName(BOOTSTRAP + "$GameSelection");
        Method parseObject = bootstrapType.getDeclaredMethod(
                "parseObject", byte[].class, String.class);
        parseObject.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> coreObject = (Map<String, Object>) parseObject.invoke(
                null, Files.readAllBytes(Path.of(arguments[0])),
                "core_manifest_invalid");
        boolean coreV2 = "smb-runtime-core-manifest-v2".equals(
                coreObject.get("schema"));
        Method parseCore = coreManifestType.getDeclaredMethod(
                "parse", Map.class, boolean.class);
        parseCore.setAccessible(true);
        Object coreManifest = parseCore.invoke(null, coreObject, coreV2);
        String gameStatus = arguments.length == 7 ? arguments[4] : "certified";
        String gameBuild = arguments.length == 7 ? arguments[5]
                : (String) coreObject.get("gameBuild");
        String gameHash = arguments.length == 7 ? arguments[6]
                : (String) coreObject.get("gameJarSha256");
        Constructor<?> selection = gameSelectionType.getDeclaredConstructor(
                Path.class, String.class, String.class, String.class);
        selection.setAccessible(true);
        Object game = selection.newInstance(Path.of(arguments[0]), gameStatus,
                gameBuild, gameHash.toUpperCase(java.util.Locale.ROOT));
        Method verify = bootstrapType.getDeclaredMethod(
                "verifyModuleDirectory", Path.class, coreManifestType,
                gameSelectionType);
        verify.setAccessible(true);

        String expectedResult = arguments[2];
        String expectedValue = arguments[3];
        try {
            Object result = verify.invoke(null, Path.of(arguments[1]),
                    coreManifest, game);
            if (!"success".equals(expectedResult)) {
                throw new AssertionError("expected failure " + expectedValue);
            }
            SMBRuntimeBootstrap.ModulePlan plan =
                    (SMBRuntimeBootstrap.ModulePlan) result;
            String observed = plan.moduleProtocol + "|"
                    + plan.entrypoint;
            if (!expectedValue.equals(observed)) {
                throw new AssertionError("unexpected plan: " + observed);
            }
            System.out.println(
                    "SMB_RUNTIME_TWIN_MANIFEST_PASS result=success value="
                            + observed);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            String observed = cause == null ? "" : cause.getMessage();
            if (!"error".equals(expectedResult)
                    || !expectedValue.equals(observed)) {
                throw new AssertionError("unexpected failure: " + observed,
                        cause);
            }
            System.out.println(
                    "SMB_RUNTIME_TWIN_MANIFEST_PASS result=error value="
                            + observed);
        }
    }
}
