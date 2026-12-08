import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Application class-loader route: after the official loader initialized the
 * Runtime, prints the game profile the core admitted.
 */
public final class SMBRuntimeGameProfileRouteProbe {
    private SMBRuntimeGameProfileRouteProbe() {
    }

    public static void main(String[] arguments) throws Exception {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        Class<?> loaderType = loader.getClass();
        if (!"com.simbaproduz.smbruntime.bootstrap.SMBRuntimeApplicationClassLoader"
                .equals(loaderType.getName())) {
            throw new IllegalStateException(
                    "Unexpected system loader: " + loaderType.getName());
        }
        boolean enabled;
        try {
            Field enabledField = loaderType.getDeclaredField("runtimeEnabled");
            enabledField.setAccessible(true);
            enabled = enabledField.getBoolean(loader);
        } catch (NoSuchFieldException exception) {
            // Bootstrap 0.7.0: the core is admitted when the loader reaches
            // READY; it starts later, when the bridge hands instrumentation.
            Field stateField = loaderType.getDeclaredField(
                    "runtimeInitializationState");
            stateField.setAccessible(true);
            enabled = stateField.getInt(loader) == 2;
        }
        String status = "{}";
        if (enabled) {
            Class<?> report = Class.forName(
                    "com.simbaproduz.smbruntime.SMBRuntimeReport", true, loader);
            Method statusJson = report.getDeclaredMethod("getStatusJson");
            statusJson.setAccessible(true);
            status = (String) statusJson.invoke(null);
        }
        System.out.println("SMB_RUNTIME_GAME_PROFILE_ROUTE runtimeEnabled="
                + enabled + " status=" + status);
    }
}
