import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Verifies lazy official-loader initialization against a dispatcher core. */
public final class SMBRuntimeClassLoaderDispatcherSmoke {
    private SMBRuntimeClassLoaderDispatcherSmoke() {
    }

    public static void main(String[] arguments) throws Exception {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        Class<?> loaderType = loader.getClass();
        if (!"com.simbaproduz.smbruntime.bootstrap.SMBRuntimeApplicationClassLoader"
                .equals(loaderType.getName())) {
            throw new IllegalStateException(
                    "Unexpected system loader: " + loaderType.getName());
        }

        Field enabledField = loaderType.getDeclaredField("runtimeEnabled");
        enabledField.setAccessible(true);
        Field stateField = loaderType.getDeclaredField(
                "runtimeInitializationState");
        stateField.setAccessible(true);
        Field readyField = loaderType.getDeclaredField("RUNTIME_READY");
        readyField.setAccessible(true);
        if (!enabledField.getBoolean(loader)
                || stateField.getInt(loader) != readyField.getInt(null)) {
            throw new IllegalStateException(
                    "Dispatcher core did not finish lazy initialization.");
        }

        Field targetsField = loaderType.getDeclaredField("targetClasses");
        targetsField.setAccessible(true);
        Object rawTargets = targetsField.get(loader);
        if (!(rawTargets instanceof Set<?> targets) || targets.size() != 8) {
            throw new IllegalStateException(
                    "Dispatcher target surface changed: " + rawTargets);
        }
        Field transformerField = loaderType.getDeclaredField("transformer");
        transformerField.setAccessible(true);
        Object transformer = transformerField.get(loader);
        if (transformer == null
                || !"com.simbaproduz.smbruntime.SMBRuntimeOfflineDispatcher"
                        .equals(transformer.getClass().getName())) {
            throw new IllegalStateException(
                    "Offline dispatcher was not selected: " + transformer);
        }

        Class<?> modules = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeModules", true, loader);
        Method summary = modules.getDeclaredMethod("statusSummary");
        summary.setAccessible(true);
        String states = (String) summary.invoke(null);
        if (!states.contains("SMB_TattooStudio=installed")
                || !states.contains("SMB_TreeScale=installed_offline")) {
            throw new IllegalStateException(
                    "Dispatcher module states changed: " + states);
        }

        String runtimeReport = readConfiguredReport("smb.runtime.report");
        requireEvent(runtimeReport, "classloader_dispatcher_ready");
        requireEvent(runtimeReport, "classloader_runtime_ready");
        requireEvent(runtimeReport, "offline_dispatcher_modules_ready");
        if (!runtimeReport.contains("\"treeScale\":\"true\"")
                || runtimeReport.contains("BootstrapMethodError")
                || runtimeReport.contains("getSystemClassLoader")) {
            throw new IllegalStateException(
                    "Runtime dispatcher report failed: " + runtimeReport);
        }

        String treeScaleReport = readConfiguredReport("smb.treescale.report");
        requireEvent(treeScaleReport, "module_offline_installed");
        if (occurrences(treeScaleReport, "\"event\":\"transform_applied\"") != 3
                || treeScaleReport.contains("BootstrapMethodError")
                || treeScaleReport.contains("getSystemClassLoader")) {
            throw new IllegalStateException(
                    "TreeScale offline report failed: " + treeScaleReport);
        }

        System.out.println(
                "SMB_RUNTIME_CLASSLOADER_DISPATCHER_SMOKE_PASS targets=8"
                + " tattoo=installed treeScale=installed_offline"
                + " transforms=3 lazyInitialization=ready"
                + " events=dispatcher,runtime");
    }

    private static String readConfiguredReport(String property) throws Exception {
        String value = System.getProperty(property, "").trim();
        if (value.isEmpty()) {
            throw new IllegalStateException("Report path not configured: " + property);
        }
        return Files.readString(Path.of(value));
    }

    private static void requireEvent(String report, String event) {
        if (!report.contains("\"event\":\"" + event + "\"")) {
            throw new IllegalStateException("Missing event " + event + ": " + report);
        }
    }

    private static int occurrences(String value, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = value.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }
}
