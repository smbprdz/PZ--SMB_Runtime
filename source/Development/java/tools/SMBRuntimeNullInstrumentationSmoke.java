import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;

/** Regression probe for the official system-class-loader route. */
public final class SMBRuntimeNullInstrumentationSmoke {
    private SMBRuntimeNullInstrumentationSmoke() {
    }

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 1) {
            throw new IllegalArgumentException("Expected <projectzomboid.jar>.");
        }
        Path gameJar = Path.of(arguments[0]).toAbsolutePath().normalize();
        Class<?> report = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeReport");
        Method initialize = report.getDeclaredMethod("initialize", String.class);
        initialize.setAccessible(true);
        initialize.invoke(null, "client");

        Class<?> modules = Class.forName(
                "com.simbaproduz.smbruntime.SMBRuntimeModules");
        Method install = modules.getDeclaredMethod("installClientModules",
                Instrumentation.class, Path.class);
        install.setAccessible(true);
        try {
            install.invoke(null, null, gameJar);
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

        Method summaryMethod = modules.getDeclaredMethod("statusSummary");
        summaryMethod.setAccessible(true);
        String summary = (String) summaryMethod.invoke(null);
        if (!summary.contains("SMB_TreeScale=waiting_bootstrap_upgrade")
                || !summary.contains("SMB_TattooStudio=installed")) {
            throw new IllegalStateException(
                    "Unexpected null-instrumentation module state: " + summary);
        }
        System.out.println(
                "SMB_RUNTIME_NULL_INSTRUMENTATION_SMOKE_PASS modules=" + summary);
    }
}
