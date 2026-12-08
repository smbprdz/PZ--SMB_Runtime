import java.nio.file.Path;

/** Build-only agent/classloader smoke. This class is never shipped to players. */
public final class SMBRuntimeAgentSmoke {
    private SMBRuntimeAgentSmoke() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 2) {
            throw new IllegalArgumentException(
                    "Expected <agent.jar> <presence|client|server>.");
        }
        Path expected = Path.of(arguments[0]).toAbsolutePath().normalize();
        verifySource("com.simbaproduz.smbruntime.SMBRuntimeAgent", expected);
        if ("client".equals(arguments[1])) {
            Class.forName("zombie.core.skinnedmodel.visual.HumanVisual", false,
                    ClassLoader.getSystemClassLoader());
            Class.forName("zombie.iso.objects.IsoDeadBody", false,
                    ClassLoader.getSystemClassLoader());
            Class.forName("zombie.network.GameServer", false,
                    ClassLoader.getSystemClassLoader());
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeHooks", expected);
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeLifecycleHooks",
                    expected);
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeLuaBridge", expected);
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeModules", expected);
            verifySource("com.simbaproduz.treescale.TreeScaleModule", expected);
            verifySource("com.simbaproduz.treescale.TreeScaleRuntime", expected);
            verifyTattooStudioSurface(expected);
            verifyTreeScaleInstalled();
            verifyTreeScaleGate();
            verifyTattooStudioInstalled();
        } else if ("server".equals(arguments[1])) {
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeLuaBridge", expected);
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeTransformer", expected);
            Class.forName("zombie.Lua.LuaManager$Exposer", false,
                    ClassLoader.getSystemClassLoader());
            Class.forName("zombie.iso.objects.IsoDeadBody", false,
                    ClassLoader.getSystemClassLoader());
            Class.forName("zombie.network.GameServer", false,
                    ClassLoader.getSystemClassLoader());
            verifySource("com.simbaproduz.smbruntime.SMBRuntimeLifecycleHooks",
                    expected);
        } else if (!"presence".equals(arguments[1])) {
            throw new IllegalArgumentException("Unknown smoke mode: " + arguments[1]);
        }
        System.out.println("SMB_RUNTIME_AGENT_SMOKE_PASS source=" + expected
                + " mode=" + arguments[1]);
    }

    private static void verifyTattooStudioInstalled() throws Exception {
        Class<?> module = Class.forName(
                "com.simbaproduz.tattoostudio.TattooStudioModule", false,
                ClassLoader.getSystemClassLoader());
        Object state = module.getMethod("state").invoke(null);
        if (!"INSTALLED".equals(String.valueOf(state))) {
            throw new IllegalStateException("Tattoo Studio module state is " + state);
        }
        String capabilities = String.valueOf(
                module.getMethod("capabilitiesJson").invoke(null));
        if (!capabilities.contains("\"status\":\"ready\"")
                || !capabilities.contains("\"moduleVersion\":\"0.2.0\"")
                || !capabilities.contains("\"nativePicker\":true")
                || !capabilities.contains("\"requiredProfiles\":4")
                || !capabilities.contains("\"liveTattooPreview\":true")
                || !capabilities.contains(
                        "\"visiblePreviewRequiresCompositionProof\":true")
                || !capabilities.contains("\"projection1024\":true")
                || !capabilities.contains("\"fourProfileConfirmation\":true")
                || !capabilities.contains("\"packGeneration\":true")
                || !capabilities.contains("\"addonInspection\":true")
                || !capabilities.contains("\"addonAddAndCopy\":true")) {
            throw new IllegalStateException(
                    "Tattoo Studio 0.2.0 capabilities are incomplete");
        }
    }

    private static void verifyTattooStudioSurface(Path expected) throws Exception {
        for (String className : new String[] {
            "TattooStudioCache$CacheEntry",
            "TattooStudioCache$DirectoryIdentity",
            "TattooStudioCache$FilesystemIdentity",
            "TattooStudioCache",
            "TattooStudioCapabilities$1",
            "TattooStudioCapabilities",
            "TattooStudioConstants$ClassPin",
            "TattooStudioConstants",
            "TattooStudioException",
            "TattooStudioHash",
            "TattooStudioImage",
            "TattooStudioImportService$Decoded",
             "TattooStudioImportService$SourceIdentity",
             "TattooStudioImportService",
             "TattooStudioJson",
             "TattooStudioLuaBridge",
             "TattooStudioExportService",
             "TattooStudioProjectionService",
             "TattooStudioSceneAccess",
             "TattooStudioSceneProfileService",
             "TattooStudioSurfaceProjector",
             "TattooStudioModule$State",
            "TattooStudioModule",
            "TattooStudioPicker",
            "TattooStudioPng"
        }) {
            verifySource("com.simbaproduz.tattoostudio." + className, expected);
        }
    }

    private static void verifySource(String className, Path expected) throws Exception {
        Class<?> type = Class.forName(className, false, ClassLoader.getSystemClassLoader());
        Path actual = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                .toAbsolutePath().normalize();
        if (!expected.equals(actual)) {
            throw new IllegalStateException(className + " loaded from " + actual
                    + " instead of " + expected);
        }
    }

    private static void verifyTreeScaleInstalled() throws Exception {
        Class<?> module = Class.forName(
                "com.simbaproduz.treescale.TreeScaleModule", false,
                ClassLoader.getSystemClassLoader());
        Object state = module.getMethod("state").invoke(null);
        if (!"INSTALLED".equals(String.valueOf(state))) {
            throw new IllegalStateException("TreeScale module state is " + state);
        }
    }

    private static void verifyTreeScaleGate() throws Exception {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        Class<?> runtime = Class.forName(
                "com.simbaproduz.treescale.TreeScaleRuntime", false, loader);
        var isEnabled = runtime.getMethod("isEnabled");
        if (!Boolean.FALSE.equals(isEnabled.invoke(null))) {
            throw new IllegalStateException("TreeScale gate did not start disabled");
        }

        Class<?> modules = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeModules", false, loader);
        var setEnabled = modules.getDeclaredMethod(
                "setTreeScaleEnabled", boolean.class, String.class);
        setEnabled.setAccessible(true);
        if (!Boolean.TRUE.equals(setEnabled.invoke(null, true, "agent-smoke"))
                || !Boolean.TRUE.equals(isEnabled.invoke(null))) {
            throw new IllegalStateException("TreeScale gate did not enable");
        }
        if (!Boolean.FALSE.equals(setEnabled.invoke(null, false, "agent-smoke"))
                || !Boolean.FALSE.equals(isEnabled.invoke(null))) {
            throw new IllegalStateException("TreeScale gate did not disable");
        }
    }
}
