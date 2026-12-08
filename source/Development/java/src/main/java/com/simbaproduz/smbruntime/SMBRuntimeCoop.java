package com.simbaproduz.smbruntime;

import java.net.URL;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Carries SMB Runtime into the server the game starts for its own Host
 * button ({@code zombie.network.CoopMaster.launchServer}).
 *
 * <p>The game builds that server's Java command itself and copies neither the
 * launcher {@code vmArgs} nor the client agents, so the hosted server used to
 * start without Runtime. The client core, already running, adds exactly the
 * arguments the dedicated installer writes: the stable bootstrap as a Java
 * agent, {@code smb.runtime.mode=server} and the same game JAR. The child then
 * repeats the whole verification on its own (signed core, certified game
 * profile, accepted sequence, signed modules). When the launcher bytes are a
 * copy another mod hands the JVM, the {@code -javaagent:} argument that mod
 * puts first can keep its place, but only for an agent the Runtime selected
 * at startup from the {@code <root>/agent/<name>.jar} arrangement, at the
 * same absolute path and with the same digest it had then. No external
 * arguments are added by the Runtime. When the client accepted the SMB
 * instrumentation bridge, the child gets that same JAR as a second agent
 * (digest pinned by the core) and {@code smb.runtime.lateTargets=bridge}, so
 * a class another agent loaded before the Runtime can still be
 * retransformed in the hosted server.</p>
 *
 * <p>Every precondition is checked right before the list is touched. When one
 * fails the list stays exactly as the game built it, the reason is reported
 * and the hosted server starts without Runtime, as before. This class never
 * throws into the game.</p>
 */
public final class SMBRuntimeCoop {
    static final String MODE_ARGUMENT = "-Dsmb.runtime.mode=server";
    static final String GAME_JAR_PREFIX = "-Dsmb.runtime.gameJar=";
    static final String AGENT_PREFIX = "-javaagent:";
    static final String REPORT_PREFIX = "-Dsmb.runtime.report=";
    static final String SERVER_MAIN = "zombie.network.GameServer";
    private static final String BOOTSTRAP_CONFIG = "bootstrap-config.json";
    static final String LATE_ARGUMENT = "-D" + SMBRuntimeLateTargets.LATE_PROPERTY
            + "=" + SMBRuntimeLateTargets.LATE_BRIDGE;
    private static final AtomicReference<Plan> PLAN = new AtomicReference<>();
    private static final AtomicReference<Path> BRIDGE = new AtomicReference<>();

    private SMBRuntimeCoop() {
    }

    /** What the client proved at startup; the child gets only these values. */
    record Plan(Path bootstrapJar, String bootstrapSha256, Path gameJar,
            Path report) {
    }

    /**
     * Client startup: remembers the stable bootstrap the JVM loaded its system
     * class loader from and the admitted game JAR. Returns {@code null} when
     * propagation is ready, otherwise the reason it is not.
     */
    static String enable(Path gameJar) {
        try {
            Path bootstrap = systemLoaderJar();
            if (bootstrap == null) {
                return disable("bootstrap_loader_unavailable");
            }
            String reason = checkFiles(bootstrap, gameJar);
            if (reason != null) {
                return disable(reason);
            }
            Path report = childReport();
            PLAN.set(new Plan(bootstrap, SMBRuntimeHash.sha256(bootstrap),
                    gameJar.toAbsolutePath().normalize(), report));
            SMBRuntimeReport.event("coop_propagation_ready",
                    "bootstrap", bootstrap.toString());
            return null;
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            return disable("enable_failed_" + throwable.getClass().getSimpleName());
        }
    }

    /**
     * The instrumentation bridge the client accepted (its JAR's digest is
     * pinned by the core). The hosted server gets the same JAR as a second
     * agent, so a class another agent loaded early can still be
     * retransformed there.
     */
    static void rememberBridge(Path bridgeJar) {
        if (bridgeJar != null) {
            BRIDGE.set(bridgeJar.toAbsolutePath().normalize());
        }
    }

    /** The bridge argument for the child, or {@code null} when it cannot go. */
    private static Path childBridge() {
        Path bridge = BRIDGE.get();
        try {
            if (bridge == null || !Files.isRegularFile(bridge, LinkOption.NOFOLLOW_LINKS)
                    || !encodableOnCommandLine(bridge.toString())
                    || !SMBRuntimeConstants.INSTRUMENT_BRIDGE_JAR_SHA256.contains(
                            SMBRuntimeHash.sha256(bridge))) {
                return null;
            }
        } catch (Exception exception) {
            return null;
        }
        return bridge;
    }

    private static String disable(String reason) {
        PLAN.set(null);
        SMBRuntimeReport.event("coop_propagation_unavailable",
                "reason", reason);
        return reason;
    }

    /**
     * Called by the transformed {@code CoopMaster.launchServer} with the
     * argument list right before {@code new ProcessBuilder(list)}.
     */
    public static void propagate(List<String> arguments) {
        propagate(arguments, false);
    }

    /** Entry installed only in a launcher copy another mod hands the JVM. */
    public static void propagateWithCompanion(List<String> arguments) {
        propagate(arguments, true);
    }

    private static void propagate(List<String> arguments, boolean companionRoute) {
        try {
            String reason = propagateInto(arguments, companionRoute);
            if (reason == null) {
                SMBRuntimeReport.event("coop_child_runtime_propagated",
                        "arguments", Integer.toString(arguments.size()));
            } else {
                SMBRuntimeReport.event("coop_child_without_runtime",
                        "reason", reason);
                System.out.println("[SMB Runtime] hosted server starts"
                        + " without SMB Runtime: " + reason);
            }
        } catch (Throwable throwable) {
            rethrowFatal(throwable);
            try {
                SMBRuntimeReport.event("coop_child_without_runtime",
                        "reason", "propagate_failed_"
                                + throwable.getClass().getSimpleName());
            } catch (Throwable ignored) {
                // Reporting is best-effort; the hosted server must still start.
            }
        }
    }

    /** @return {@code null} when the arguments were added, otherwise why not */
    static String propagateInto(List<String> arguments) throws Exception {
        return propagateInto(arguments, false);
    }

    static String propagateInto(List<String> arguments, boolean companionRoute)
            throws Exception {
        if (arguments == null || arguments.size() < 2) {
            return "arguments_unexpected";
        }
        int mainIndex = arguments.indexOf(SERVER_MAIN);
        if (mainIndex < 1) {
            return "not_a_game_server";
        }
        List<SMBRuntimeTargetSources.AgentRoot> companions = companionRoute
                ? SMBRuntimeTargetSources.agentRoots() : List.of();
        if (companionRoute && hasImplicitJvmOptions()) {
            return "companion_implicit_jvm_options";
        }
        int insertIndex = 1;
        for (int argIndex = 0; argIndex < arguments.size(); argIndex++) {
            String argument = arguments.get(argIndex);
            if (argument == null) {
                return "arguments_unexpected";
            }
            if (argIndex == 1 && argIndex < mainIndex && !companions.isEmpty()
                    && argument.startsWith(AGENT_PREFIX)
                    && matchesInheritedAgent(argument, companions)) {
                insertIndex++;
                continue;
            }
            if (argument.startsWith("-Dsmb.runtime.")
                    || argument.startsWith(AGENT_PREFIX)
                    || argument.startsWith("-agentpath:")
                    || argument.startsWith("-agentlib:")
                    || argument.startsWith("-Djava.system.class.loader=")) {
                return "child_already_has_agent_or_runtime";
            }
        }
        if (SMBRuntimeReport.isNoGo()) {
            return "client_runtime_no_go";
        }
        Plan plan = PLAN.get();
        if (plan == null) {
            return "propagation_not_ready";
        }
        String reason = checkFiles(plan.bootstrapJar(), plan.gameJar());
        if (reason != null) {
            return reason;
        }
        if (!plan.bootstrapSha256().equals(
                SMBRuntimeHash.sha256(plan.bootstrapJar()))) {
            return "bootstrap_changed_since_startup";
        }
        int index = insertIndex;
        arguments.add(index++, AGENT_PREFIX + plan.bootstrapJar());
        Path bridge = childBridge();
        if (bridge != null) {
            arguments.add(index++, AGENT_PREFIX + bridge);
        }
        arguments.add(index++, MODE_ARGUMENT);
        arguments.add(index++, GAME_JAR_PREFIX + plan.gameJar());
        if (bridge != null) {
            arguments.add(index++, LATE_ARGUMENT);
        }
        if (plan.report() != null) {
            arguments.add(index, REPORT_PREFIX + plan.report());
        }
        return null;
    }

    // A child can receive more JVM arguments than the launcher list contains.
    private static boolean hasImplicitJvmOptions() {
        for (String variable : List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS",
                "_JAVA_OPTIONS")) {
            String value = System.getenv(variable);
            if (value != null && !value.isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesInheritedAgent(String argument,
            List<SMBRuntimeTargetSources.AgentRoot> companions) throws Exception {
        Path child = agentPath(argument);
        if (child == null || !child.isAbsolute()
                || !encodableOnCommandLine(child.toString())
                || !Files.isRegularFile(child, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        Path normalized = child.normalize();
        for (SMBRuntimeTargetSources.AgentRoot companion : companions) {
            if (normalized.equals(companion.agentJar())) {
                return companion.agentSha256().equals(SMBRuntimeHash.sha256(child));
            }
        }
        return false;
    }

    private static Path agentPath(String argument) {
        if (!argument.startsWith(AGENT_PREFIX)) {
            return null;
        }
        String value = argument.substring(AGENT_PREFIX.length());
        if (value.isBlank() || value.indexOf('=') >= 0) {
            return null;
        }
        try {
            return Path.of(value);
        } catch (InvalidPathException exception) {
            return null;
        }
    }

    private static String checkFiles(Path bootstrap, Path gameJar) {
        if (bootstrap == null || !Files.isRegularFile(bootstrap,
                LinkOption.NOFOLLOW_LINKS)) {
            return "bootstrap_missing";
        }
        Path config = bootstrap.resolveSibling(BOOTSTRAP_CONFIG);
        if (!Files.isRegularFile(config, LinkOption.NOFOLLOW_LINKS)) {
            return "bootstrap_config_missing";
        }
        if (gameJar == null || !Files.isRegularFile(gameJar)) {
            return "game_jar_missing";
        }
        if (!encodableOnCommandLine(bootstrap.toString())
                || !encodableOnCommandLine(gameJar.toString())) {
            return "path_outside_command_line_encoding";
        }
        return null;
    }

    /**
     * The child Java launcher reads its arguments in the platform encoding; a
     * path it cannot hold would make the agent path unreadable and stop the
     * hosted server, so such a path is never passed.
     */
    private static boolean encodableOnCommandLine(String value) {
        String name = System.getProperty("sun.jnu.encoding", "").trim();
        if (name.isEmpty()) {
            return true;
        }
        try {
            return java.nio.charset.Charset.forName(name).newEncoder()
                    .canEncode(value);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static Path systemLoaderJar() throws Exception {
        ClassLoader system = ClassLoader.getSystemClassLoader();
        if (system == null || !SMBRuntimeConstants.APPLICATION_CLASS_LOADER
                .equals(system.getClass().getName())) {
            return null;
        }
        ProtectionDomain domain = system.getClass().getProtectionDomain();
        CodeSource source = domain == null ? null : domain.getCodeSource();
        URL location = source == null ? null : source.getLocation();
        if (location == null || !"file".equalsIgnoreCase(location.getProtocol())) {
            return null;
        }
        Path jar = Path.of(location.toURI()).toAbsolutePath().normalize();
        return jar.getFileName() != null
                && jar.getFileName().toString().endsWith(".jar") ? jar : null;
    }

    private static Path childReport() {
        String configured = System.getProperty("smb.runtime.report", "").trim();
        if (configured.isEmpty()) {
            return null;
        }
        try {
            Path parent = Path.of(configured).toAbsolutePath().normalize();
            String name = parent.getFileName() == null
                    ? "runtime-events.jsonl" : parent.getFileName().toString();
            int dot = name.lastIndexOf('.');
            String child = (dot > 0 ? name.substring(0, dot) : name)
                    + "-coop-server" + (dot > 0 ? name.substring(dot) : "");
            return parent.resolveSibling(child);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    static void resetForTest() {
        PLAN.set(null);
    }

    static void planForTest(Plan plan) {
        PLAN.set(plan);
    }

    private static void rethrowFatal(Throwable throwable) {
        if (throwable instanceof VirtualMachineError error) {
            throw error;
        }
    }
}
