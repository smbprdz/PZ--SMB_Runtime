import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Verifies that the dispatcher-aware bootstrap still consumes an old core. */
public final class SMBRuntimeClassLoaderFallbackSmoke {
    private SMBRuntimeClassLoaderFallbackSmoke() {
    }

    public static void main(String[] arguments) throws Exception {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        if (!"com.simbaproduz.smbruntime.bootstrap.SMBRuntimeApplicationClassLoader"
                .equals(loader.getClass().getName())) {
            throw new IllegalStateException(
                    "Unexpected system loader: " + loader.getClass().getName());
        }

        Field enabledField = loader.getClass().getDeclaredField("runtimeEnabled");
        enabledField.setAccessible(true);
        if (!enabledField.getBoolean(loader)) {
            throw new IllegalStateException("Legacy core did not enable Runtime.");
        }
        Field stateField = loader.getClass().getDeclaredField(
                "runtimeInitializationState");
        stateField.setAccessible(true);
        Field readyField = loader.getClass().getDeclaredField("RUNTIME_READY");
        readyField.setAccessible(true);
        if (stateField.getInt(loader) != readyField.getInt(null)) {
            throw new IllegalStateException(
                    "Runtime did not finish lazy system-loader initialization.");
        }
        Field targetsField = loader.getClass().getDeclaredField("targetClasses");
        targetsField.setAccessible(true);
        Object rawTargets = targetsField.get(loader);
        if (!(rawTargets instanceof Set<?> targets) || targets.size() != 5) {
            throw new IllegalStateException(
                    "Legacy fallback target surface changed: " + rawTargets);
        }
        Field transformerField = loader.getClass().getDeclaredField("transformer");
        transformerField.setAccessible(true);
        Object transformer = transformerField.get(loader);
        if (transformer == null
                || !"com.simbaproduz.smbruntime.SMBRuntimeTransformer"
                        .equals(transformer.getClass().getName())) {
            throw new IllegalStateException(
                    "Legacy transformer was not selected: " + transformer);
        }

        Class<?> modules = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeModules", true, loader);
        Method summary = modules.getDeclaredMethod("statusSummary");
        summary.setAccessible(true);
        String states = (String) summary.invoke(null);
        if (!states.contains("SMB_TattooStudio=installed")
                || !states.contains("SMB_TreeScale=skipped_no_instrumentation")) {
            throw new IllegalStateException(
                    "Old core module behavior changed: " + states);
        }
        String reportValue = System.getProperty("smb.runtime.report", "").trim();
        if (reportValue.isEmpty()) {
            throw new IllegalStateException("Runtime report path was not configured.");
        }
        String report = Files.readString(Path.of(reportValue));
        if (!report.contains("\"event\":\"classloader_legacy_pipeline_ready\"")
                || !report.contains("\"event\":\"classloader_runtime_ready\"")) {
            throw new IllegalStateException(
                    "Lazy classloader readiness events were not emitted: " + report);
        }
        System.out.println(
                "SMB_RUNTIME_CLASSLOADER_FALLBACK_SMOKE_PASS targets=5"
                + " tattoo=installed treeScale=skipped_no_instrumentation"
                + " lazyInitialization=ready events=legacy,runtime");
    }
}
