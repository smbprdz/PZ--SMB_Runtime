package com.simbaproduz.smbruntime.bootstrap;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Official-launcher integration for SMB Runtime.
 *
 * <p>The launcher creates the configured system loader before the game's main
 * class is resolved.  We use that supported JVM hook only to put the signed
 * core and the verified leaf modules first on the application's class path.
 * This loader never defines a game class itself: every game class comes from
 * the ordinary {@link URLClassLoader} definition, with the code source and
 * signers of its JAR.  The Runtime starts when the instrumentation bridge
 * hands the JVM instrumentation to the core, which transforms game classes
 * inside their original definition.  No game class, executable or global
 * Java installation is modified.</p>
 */
public final class SMBRuntimeApplicationClassLoader extends URLClassLoader {
    private static final String REPORT_CLASS =
            "com.simbaproduz.smbruntime.SMBRuntimeReport";
    private static final String AGENT_CLASS =
            "com.simbaproduz.smbruntime.SMBRuntimeAgent";
    private static final String ROUTE_METHOD =
            "configureClientInstrumentationRoute";
    private static final int RUNTIME_NEW = 0;
    private static final int RUNTIME_INITIALIZING = 1;
    private static final int RUNTIME_READY = 2;
    private static final int RUNTIME_FAILED = 3;

    private final List<SMBRuntimeBootstrap.ModulePlan> modulePlans =
            new ArrayList<>();
    private SMBRuntimeBootstrap.ClassLoaderPlan classLoaderPlan;
    private int runtimeInitializationState = RUNTIME_NEW;

    /** The JVM passes its provisional parent; platform is the safe boundary. */
    public SMBRuntimeApplicationClassLoader(ClassLoader ignoredParent) {
        super(new URL[0], ClassLoader.getPlatformClassLoader());
        prepare();
    }

    /**
     * Performs only bootstrap-safe path and URL preparation.
     *
     * <p>The JVM invokes this constructor while its system loader is still
     * being installed.  Initializing Runtime here is unsafe because ordinary
     * application code may legitimately use {@code invokedynamic}; the JDK
     * can consult the system loader while linking those call sites.  Core
     * initialization is therefore deferred until the first application
     * {@link #findClass(String)} call after the constructor has returned.</p>
     */
    private void prepare() {
        SMBRuntimeBootstrap.ClassLoaderPlan plan =
                SMBRuntimeBootstrap.prepareClassLoader();
        if (plan == null) {
            runtimeInitializationState = RUNTIME_FAILED;
            addOriginalClassPath();
            diagnostic("classloader_disabled");
            return;
        }
        try {
            // Core wins over any stale copy that may be present in the game path.
            addURL(plan.coreJar.toUri().toURL());
            for (SMBRuntimeBootstrap.ModulePlan module : plan.modules) {
                try {
                    addURL(module.moduleJar.toUri().toURL());
                    modulePlans.add(module);
                } catch (Throwable throwable) {
                    diagnostic("module_url_skipped:" + module.moduleId);
                }
            }
            classLoaderPlan = plan;
        } catch (Throwable throwable) {
            runtimeInitializationState = RUNTIME_FAILED;
            diagnostic("classloader_plan_disabled:" + throwable.getClass().getName());
        }
        addOriginalClassPath();
    }

    /**
     * Hands the verified plan to the core once the custom loader is the
     * installed system loader.  Core classes loaded here enter
     * {@code findClass} again on the same thread; the INITIALIZING state
     * lets them through without restarting initialization.
     */
    private synchronized void ensureRuntimeInitialized() {
        if (runtimeInitializationState != RUNTIME_NEW) {
            return;
        }
        SMBRuntimeBootstrap.ClassLoaderPlan plan = classLoaderPlan;
        if (plan == null) {
            runtimeInitializationState = RUNTIME_FAILED;
            return;
        }

        // Fail-safe for any unexpected findClass call made before the JVM has
        // published this instance as its system loader.  Keep NEW so the next
        // ordinary application load retries.
        try {
            if (ClassLoader.getSystemClassLoader() != this) {
                diagnostic("classloader_runtime_deferred");
                return;
            }
        } catch (IllegalStateException exception) {
            diagnostic("classloader_runtime_deferred");
            return;
        }

        runtimeInitializationState = RUNTIME_INITIALIZING;
        try {
            initializeCore();
            runtimeInitializationState = RUNTIME_READY;
            reportEvent("classloader_runtime_ready", "coreVersion", plan.coreVersion,
                    "route", "instrumentation");
        } catch (Throwable throwable) {
            runtimeInitializationState = RUNTIME_FAILED;
            reportEvent("classloader_runtime_disabled",
                    "detail", throwable.getClass().getName());
            diagnostic("classloader_runtime_disabled:" + throwable.getClass().getName());
        }
    }

    private void addOriginalClassPath() {
        String value = System.getProperty("java.class.path", "");
        if (value.isBlank()) {
            return;
        }
        String separator = Pattern.quote(System.getProperty("path.separator", ";"));
        for (String entry : value.split(separator, -1)) {
            if (entry.isBlank()) {
                continue;
            }
            try {
                addURL(Path.of(entry).toAbsolutePath().normalize().toUri().toURL());
            } catch (Exception exception) {
                diagnostic("classpath_entry_skipped");
            }
        }
    }

    /**
     * JVM Instrumentation compatibility hook.
     *
     * <p>When a custom system class loader is configured, the JVM asks that
     * loader to append startup agents and later
     * {@code appendToSystemClassLoaderSearch} entries.  The method name and
     * descriptor are part of that JDK contract even though it is invoked by
     * the VM rather than ordinary application code.</p>
     */
    @SuppressWarnings("unused")
    private void appendToClassPathForInstrumentation(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    "instrumentation class path must not be blank");
        }
        try {
            Path candidate = Path.of(value).toRealPath();
            if (!Files.isRegularFile(candidate)) {
                throw new IOException(
                        "instrumentation class path is not a regular file");
            }
            addURL(candidate.toUri().toURL());
            diagnostic("instrumentation_classpath_appended");
        } catch (IOException | RuntimeException exception) {
            diagnostic("instrumentation_classpath_rejected");
            throw new IllegalArgumentException(
                    "invalid instrumentation class path", exception);
        }
    }

    private void initializeCore() throws Exception {
        Class<?> report = Class.forName(REPORT_CLASS, true, this);
        invokeStatic(report, "initialize", new Class<?>[] {String.class}, "client");

        Class<?> agent = Class.forName(AGENT_CLASS, true, this);
        Method route;
        try {
            route = agent.getMethod(ROUTE_METHOD);
        } catch (NoSuchMethodException exception) {
            throw new IllegalStateException("core_without_instrumentation_route");
        }
        if (!Modifier.isStatic(route.getModifiers())
                || route.getReturnType() != void.class) {
            throw new IllegalStateException("core_route_contract_invalid");
        }
        invoke(route, null);
        SMBRuntimeBootstrap.handOffGameProfile(agent, classLoaderPlan.game);
        SMBRuntimeBootstrap.admitGameProfile(agent, classLoaderPlan.game);
        List<SMBRuntimeBootstrap.ModulePlan> verifiedModules =
                SMBRuntimeBootstrap.verifyModuleEntrypointSources(
                        modulePlans, this);
        modulePlans.clear();
        modulePlans.addAll(verifiedModules);
        Method configure = agent.getMethod("configureModules", String[].class);
        invoke(configure, null,
                (Object) modulePlans.stream()
                        .map(SMBRuntimeBootstrap.ModulePlan::encode)
                        .toArray(String[]::new));
        reportEvent("classloader_waiting_instrumentation",
                "modules", Integer.toString(modulePlans.size()));
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        ensureRuntimeInitialized();
        return super.findClass(name);
    }

    private static Object invokeStatic(Class<?> type, String name,
            Class<?>[] parameterTypes, Object... arguments) throws Exception {
        Method method = type.getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return invoke(method, null, arguments);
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

    private void reportEvent(String event, String... fields) {
        try {
            // The custom loader class itself is defined by the JVM's
            // provisional builtin loader.  Runtime core is deliberately
            // defined by this instance, so using
            // SMBRuntimeApplicationClassLoader.class.getClassLoader() here
            // silently loses every classloader_* event.
            Class<?> report = Class.forName(REPORT_CLASS, false, this);
            Method method = report.getDeclaredMethod("event", String.class,
                    String[].class);
            method.setAccessible(true);
            method.invoke(null, event, fields);
        } catch (Throwable ignored) {
            diagnostic("report_event_skipped");
        }
    }

    private static void diagnostic(String value) {
        if (Boolean.getBoolean("smb.runtime.bootstrap.verbose")) {
            System.err.println("[SMB Runtime Bootstrap] " + value);
        }
    }
}
