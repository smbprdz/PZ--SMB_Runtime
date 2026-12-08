import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.zip.ZipFile;

/** Focused contract probe for the official no-Instrumentation dispatcher. */
public final class SMBRuntimeOfflineDispatcherProbe {
    private static final String[] LEGACY_TARGET_FIELDS = {
        "CREATOR_CLASS",
        "EXPOSER_CLASS",
        "UI_MODEL_CLASS",
        "DEAD_BODY_ATLAS_CLASS",
        "DEAD_BODY_ATLAS_RENDER_JOB_CLASS"
    };
    private static final String[] TREE_TARGETS = {
        "zombie/iso/objects/IsoTree",
        "zombie/iso/fboRenderChunk/FBORenderTrees",
        "zombie/iso/fboRenderChunk/FBORenderCell"
    };

    private SMBRuntimeOfflineDispatcherProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length == 4 && "install-failure".equals(arguments[3])) {
            verifyInstallFailureIsolation(arguments);
            return;
        }
        if (arguments.length != 3) {
            throw new IllegalArgumentException(
                    "Expected <projectzomboid.jar> <published-core.jar> <candidate-core.jar>.");
        }
        Path gameJar = Path.of(arguments[0]).toAbsolutePath().normalize();
        Path publishedCore = Path.of(arguments[1]).toAbsolutePath().normalize();
        Path candidateCore = Path.of(arguments[2]).toAbsolutePath().normalize();

        Class<?> constants = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeConstants");
        LinkedHashSet<String> legacyTargets = new LinkedHashSet<>();
        for (String fieldName : LEGACY_TARGET_FIELDS) {
            var field = constants.getDeclaredField(fieldName);
            field.setAccessible(true);
            Object value = field.get(null);
            if (!(value instanceof String className)
                    || !legacyTargets.add(className)) {
                throw new IllegalStateException(
                        "Legacy constant contract changed: " + fieldName);
            }
        }

        Class<?> modules = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeModules");
        modules.getDeclaredMethod("installClientModules",
                Instrumentation.class, Path.class);
        Class<?> transformerType = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeTransformer");
        transformerType.getDeclaredMethod(
                "transformOffline", String.class, byte[].class);

        Class<?> dispatcherType = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeOfflineDispatcher");
        Method contractMethod = declared(dispatcherType, "contractVersion");
        Object contract = invoke(contractMethod, newDispatcher(dispatcherType));
        if (!Integer.valueOf(1).equals(contract)) {
            throw new IllegalStateException(
                    "Unexpected dispatcher contract version: " + contract);
        }
        Method unique = dispatcherType.getDeclaredMethod(
                "requireUniqueTargets", String[][].class);
        unique.setAccessible(true);
        unique.invoke(null, (Object) new String[][] {
            legacyTargets.toArray(String[]::new), TREE_TARGETS
        });
        boolean duplicateRejected = false;
        try {
            unique.invoke(null, (Object) new String[][] {
                new String[] {legacyTargets.getFirst()},
                new String[] {legacyTargets.getFirst()}
            });
        } catch (InvocationTargetException exception) {
            duplicateRejected = exception.getCause() instanceof IllegalStateException;
        }
        if (!duplicateRejected) {
            throw new IllegalStateException("Duplicate target ownership was accepted.");
        }

        Object dispatcher = newDispatcher(dispatcherType);
        Method targetsMethod = declared(dispatcherType, "targetClasses");
        String[] targets = (String[]) invoke(targetsMethod, dispatcher);
        LinkedHashSet<String> targetSet = new LinkedHashSet<>(Arrays.asList(targets));
        if (targetSet.size() != targets.length
                || !targetSet.containsAll(legacyTargets)
                || !targetSet.containsAll(Set.of(TREE_TARGETS))
                || targets.length != legacyTargets.size() + TREE_TARGETS.length) {
            throw new IllegalStateException(
                    "Unexpected dispatcher target surface: " + targetSet);
        }

        Method activate = declared(
                dispatcherType, "activateModules", Path.class);
        Object activation = invoke(activate, dispatcher, gameJar);
        if (!Boolean.TRUE.equals(activation)) {
            throw new IllegalStateException("TreeScale offline activation failed.");
        }
        Method dispatch = declared(dispatcherType,
                "transformOffline", String.class, byte[].class);
        if (invoke(dispatch, dispatcher, "java/lang/String", new byte[] {1}) != null) {
            throw new IllegalStateException("Unknown target did not preserve legacy null.");
        }

        try (URLClassLoader publishedLoader = new URLClassLoader(
                new URL[] {publishedCore.toUri().toURL()},
                ClassLoader.getPlatformClassLoader());
                ZipFile game = new ZipFile(gameJar.toFile())) {
            Class<?> oldTransformerType = Class.forName(
                    "com.simbaproduz.smbruntime.SMBRuntimeTransformer",
                    true, publishedLoader);
            Object oldTransformer = oldTransformerType
                    .getDeclaredConstructor().newInstance();
            Method oldTransform = oldTransformerType.getDeclaredMethod(
                    "transformOffline", String.class, byte[].class);
            oldTransform.setAccessible(true);

            for (String target : legacyTargets) {
                byte[] original = readClass(game, target);
                byte[] expected = (byte[]) invoke(
                        oldTransform, oldTransformer, target, original);
                byte[] actual = (byte[]) invoke(
                        dispatch, dispatcher, target, original);
                if (expected == null || actual == null
                        || !Arrays.equals(expected, actual)) {
                    throw new IllegalStateException(
                            "Legacy transform changed: " + target);
                }
            }

            for (String target : TREE_TARGETS) {
                byte[] original = readClass(game, target);
                byte[] transformed = (byte[]) invoke(
                        dispatch, dispatcher, target, original);
                if (transformed == null || transformed.length == 0
                        || Arrays.equals(original, transformed)) {
                    throw new IllegalStateException(
                            "TreeScale target was not transformed: " + target);
                }
            }

            Object isolated = newDispatcher(dispatcherType);
            if (!Boolean.TRUE.equals(invoke(activate, isolated, gameJar))) {
                throw new IllegalStateException(
                        "Repeated offline activation was not reusable.");
            }
            byte[] rejected = readClass(game, TREE_TARGETS[0]);
            rejected[rejected.length - 1] ^= 1;
            byte[] fallback = (byte[]) invoke(
                    dispatch, isolated, TREE_TARGETS[0], rejected);
            if (fallback != rejected) {
                throw new IllegalStateException(
                        "Optional transform failure did not return original bytes.");
            }

            String coreTarget = legacyTargets.getFirst();
            byte[] original = readClass(game, coreTarget);
            byte[] expected = (byte[]) invoke(
                    oldTransform, oldTransformer, coreTarget, original);
            byte[] afterFailure = (byte[]) invoke(
                    dispatch, isolated, coreTarget, original);
            if (!Arrays.equals(expected, afterFailure)) {
                throw new IllegalStateException(
                        "Optional failure contaminated the legacy core stage.");
            }
        }

        if (!candidateCore.toFile().isFile()) {
            throw new IllegalStateException("Candidate core disappeared during probe.");
        }
        System.out.println(
                "SMB_RUNTIME_OFFLINE_DISPATCHER_PROBE_PASS targets=" + targets.length
                + " contractVersion=1"
                + " legacy=" + legacyTargets.size()
                + " treeScale=" + TREE_TARGETS.length
                + " duplicateRejected=true failureIsolated=true legacyBytesStable=true");
    }

    private static void verifyInstallFailureIsolation(String[] arguments)
            throws Exception {
        Path gameJar = Path.of(arguments[0]).toAbsolutePath().normalize();
        Path invalidGameJar = Path.of(arguments[2]).toAbsolutePath().normalize();
        Class<?> modules = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeModules");
        Method installClientModules = declared(modules, "installClientModules",
                Instrumentation.class, Path.class);
        invoke(installClientModules, null, null, gameJar);

        Class<?> dispatcherType = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeOfflineDispatcher");
        Object dispatcher = newDispatcher(dispatcherType);
        Method activate = declared(
                dispatcherType, "activateModules", Path.class);
        if (!Boolean.FALSE.equals(invoke(
                activate, dispatcher, invalidGameJar))) {
            throw new IllegalStateException(
                    "Invalid TreeScale install was not isolated as false.");
        }

        Method summaryMethod = declared(modules, "statusSummary");
        String summary = (String) invoke(summaryMethod, null);
        if (!summary.contains("SMB_TattooStudio=installed")
                || !summary.contains("SMB_TreeScale=failed_offline")) {
            throw new IllegalStateException(
                    "Optional install failure contaminated module states: " + summary);
        }

        Method dispatch = declared(dispatcherType,
                "transformOffline", String.class, byte[].class);
        try (ZipFile game = new ZipFile(gameJar.toFile())) {
            String coreTarget = "zombie/core/skinnedmodel/model/ModelInstanceTextureCreator";
            byte[] coreOriginal = readClass(game, coreTarget);
            byte[] coreTransformed = (byte[]) invoke(
                    dispatch, dispatcher, coreTarget, coreOriginal);
            if (coreTransformed == null || coreTransformed.length == 0
                    || Arrays.equals(coreOriginal, coreTransformed)) {
                throw new IllegalStateException(
                        "Core stage stopped after optional install failure.");
            }
            byte[] treeOriginal = readClass(game, TREE_TARGETS[0]);
            byte[] treeFallback = (byte[]) invoke(
                    dispatch, dispatcher, TREE_TARGETS[0], treeOriginal);
            if (treeFallback != treeOriginal) {
                throw new IllegalStateException(
                        "Disabled optional stage did not preserve vanilla bytes.");
            }
        }
        System.out.println(
                "SMB_RUNTIME_OFFLINE_DISPATCHER_INSTALL_FAILURE_PASS"
                + " tattoo=installed treeScale=failed_offline"
                + " coreContinues=true treeFallbackOriginal=true");
    }

    private static Object newDispatcher(Class<?> type) throws Exception {
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static Method declared(Class<?> type, String name,
            Class<?>... parameterTypes) throws Exception {
        Method method = type.getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method;
    }

    private static Object invoke(Method method, Object receiver,
            Object... arguments) throws Exception {
        try {
            return method.invoke(receiver, arguments);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception checked) {
                throw checked;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw exception;
        }
    }

    private static byte[] readClass(ZipFile game, String internalName)
            throws Exception {
        var entry = game.getEntry(internalName + ".class");
        if (entry == null) {
            throw new IllegalStateException("Game class missing: " + internalName);
        }
        try (var input = game.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }
}
