package com.simbaproduz.smbruntime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

final class SMBRuntimeReport {
    private static final Object WRITE_LOCK = new Object();
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final ConcurrentHashMap<String, AtomicLong> COUNTERS =
            new ConcurrentHashMap<>();
    private static final AtomicReference<String> STATUS =
            new AtomicReference<>("not_started");
    private static final AtomicReference<String> LAST_ERROR =
            new AtomicReference<>("");
    private static final AtomicBoolean HOST_BRIDGE_TRANSFORMED =
            new AtomicBoolean();
    private static final AtomicBoolean CLIENT_BRIDGE_INSTALLED =
            new AtomicBoolean();
    private static final AtomicBoolean SERVER_BRIDGE_INSTALLED =
            new AtomicBoolean();
    private static final AtomicBoolean NO_GO = new AtomicBoolean();
    private static final AtomicReference<String> GAME_PROFILE_STATUS =
            new AtomicReference<>("");
    private static final AtomicReference<String> GAME_BUILD =
            new AtomicReference<>("");
    private static final AtomicReference<String> GAME_JAR_SHA256 =
            new AtomicReference<>("");
    private static final SMBRuntimeV2Dispatcher.DiagnosticSink
            PROTOCOL2_DIAGNOSTICS =
            new SMBRuntimeV2Dispatcher.DiagnosticSink() {
                @Override
                public void event(String moduleId, String event,
                        Map<String, String> fields) {
                    String[] values = new String[4 + fields.size() * 2];
                    values[0] = "module";
                    values[1] = moduleId;
                    values[2] = "signal";
                    values[3] = event;
                    int index = 4;
                    for (Map.Entry<String, String> entry
                            : fields.entrySet()) {
                        values[index++] = entry.getKey();
                        values[index++] = entry.getValue();
                    }
                    if (CONSOLE_SIGNALS.contains(event)
                            && !SMBRuntimeV2Dispatcher.onClassLoadThread()) {
                        eventInternal(true, true, "module_v2_event", values);
                    } else {
                        eventReportOnly("module_v2_event", values);
                    }
                }

                @Override
                public void error(String moduleId, String code,
                        String detail) {
                    // Off a class load the refusal reason reaches the
                    // console too; inside one only the report file is
                    // written, as before.
                    if (SMBRuntimeV2Dispatcher.onClassLoadThread()) {
                        eventReportOnly("module_v2_error",
                                "module", moduleId,
                                "code", code,
                                "detail", detail);
                    } else {
                        SMBRuntimeReport.event("module_v2_error",
                                "module", moduleId,
                                "code", code,
                                "detail", detail);
                    }
                }
            };
    /** Module signals that explain a refusal and reach the console. */
    private static final Set<String> CONSOLE_SIGNALS =
            Set.of("target_defined_without_module");
    private static volatile String mode = "unknown";
    private static volatile Path reportPath;

    private SMBRuntimeReport() {
    }

    static void initialize(String selectedMode) {
        mode = selectedMode;
        NO_GO.set(false);
        STATUS.set("starting");
        String configured = System.getProperty(
                "smb.runtime.report", "").trim();
        if (!configured.isEmpty()) {
            try {
                reportPath = Path.of(configured).toAbsolutePath().normalize();
                Path parent = reportPath.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.deleteIfExists(reportPath);
            } catch (IOException exception) {
                reportPath = null;
                System.err.println(
                        "[SMB Runtime] report initialization failed: "
                                + exception);
            }
        }
        event("runtime_start", "version", SMBRuntimeConstants.VERSION,
                "mode", selectedMode);
    }

    static long increment(String name) {
        return COUNTERS.computeIfAbsent(name,
                ignored -> new AtomicLong()).incrementAndGet();
    }

    static void status(String value) {
        if ("no_go".equals(value)) {
            NO_GO.set(true);
            STATUS.set(value);
        } else if (!NO_GO.get()) {
            STATUS.set(value);
        }
    }

    static void error(String code, String detail) {
        LAST_ERROR.set(code + ":" + detail);
        increment("errors");
        event("runtime_error", "code", code, "detail", detail);
    }

    static void errorReportOnly(String code, String detail) {
        LAST_ERROR.set(code + ":" + detail);
        increment("errors");
        eventReportOnly("runtime_error", "code", code,
                "detail", detail);
    }

    static SMBRuntimeV2Dispatcher.DiagnosticSink
            protocol2DiagnosticSink() {
        return PROTOCOL2_DIAGNOSTICS;
    }

    static void hostBridgeTransformed(String outputHash) {
        HOST_BRIDGE_TRANSFORMED.set(true);
        increment("hostBridgeTransforms");
        event("host_bridge_transform_applied",
                "outputSha256", outputHash);
        refreshStatus();
    }

    static void gameProfile(String status, String gameBuild,
            String gameJarSha256) {
        GAME_PROFILE_STATUS.set(status);
        GAME_BUILD.set(gameBuild);
        GAME_JAR_SHA256.set(gameJarSha256);
        event("game_profile_selected", "profile", status,
                "gameBuild", gameBuild, "gameJarSha256", gameJarSha256);
        refreshStatus();
    }

    static void bridgeInstalled(boolean server) {
        AtomicBoolean flag = server
                ? SERVER_BRIDGE_INSTALLED : CLIENT_BRIDGE_INSTALLED;
        if (flag.compareAndSet(false, true)) {
            increment(server
                    ? "serverBridgeInstalls" : "clientBridgeInstalls");
            event("lua_bridge_installed", "mode",
                    server ? "server" : "client",
                    "surface", "generic_module_host");
        }
        refreshStatus();
    }

    static String getStatusJson() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("version", SMBRuntimeConstants.VERSION);
        values.put("mode", mode);
        values.put("status", STATUS.get());
        values.put("gameProfile", GAME_PROFILE_STATUS.get());
        values.put("gameBuild", GAME_BUILD.get());
        values.put("gameJarSha256", GAME_JAR_SHA256.get());
        values.put("hostBridgeTransformed",
                Boolean.toString(HOST_BRIDGE_TRANSFORMED.get()));
        values.put("bridgeInstalled",
                Boolean.toString(CLIENT_BRIDGE_INSTALLED.get()));
        values.put("serverBridgeInstalled",
                Boolean.toString(SERVER_BRIDGE_INSTALLED.get()));
        values.put("modules", SMBRuntimeModulesV2.statusSummary());
        values.put("modulesEnabled",
                SMBRuntimeModulesV2.enabledSummary());
        values.put("moduleIssues", SMBRuntimeModulesV2.issueSummary());
        values.put("moduleDiscovery", SMBRuntimeModuleDiscovery.summary());
        values.put("noGo", Boolean.toString(NO_GO.get()));
        values.put("lastError", LAST_ERROR.get());
        return jsonObject(values);
    }

    static void event(String event, String... fields) {
        eventInternal(true, event, fields);
    }

    static void eventReportOnly(String event, String... fields) {
        eventInternal(false, event, fields);
    }

    private static void eventInternal(boolean consoleEligible,
            String event, String... fields) {
        eventInternal(consoleEligible, false, event, fields);
    }

    private static void eventInternal(boolean consoleEligible,
            boolean forceConsole, String event, String... fields) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("schema", "smb-runtime-event-v2");
        values.put("seq", Long.toString(SEQUENCE.incrementAndGet()));
        values.put("timestamp", Instant.now().toString());
        values.put("event", event);
        values.put("mode", mode);
        values.put("thread", Thread.currentThread().getName());
        if (fields != null) {
            for (int index = 0; index + 1 < fields.length; index += 2) {
                values.putIfAbsent(fields[index], fields[index + 1]);
            }
        }
        String line = jsonObject(values);
        Path target = reportPath;
        if (target != null) {
            synchronized (WRITE_LOCK) {
                try {
                    Files.writeString(target,
                            line + System.lineSeparator(),
                            StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                } catch (IOException exception) {
                    LAST_ERROR.set("report_write_failed:"
                            + exception.getClass().getSimpleName());
                    increment("errors");
                    if (consoleEligible) {
                        System.err.println(
                                "[SMB Runtime] report write failed: "
                                        + exception);
                    }
                }
            }
        }
        if (consoleEligible
                && (forceConsole
                || Boolean.getBoolean("smb.runtime.verbose")
                || event.endsWith("error")
                || event.contains("transform")
                || event.startsWith("instrument_bridge")
                || event.equals("runtime_start")
                || event.equals("game_profile_selected"))) {
            System.out.println("[SMB Runtime] " + line);
        }
    }

    static boolean isNoGo() {
        return NO_GO.get();
    }

    private static void refreshStatus() {
        if (NO_GO.get()) {
            return;
        }
        boolean bridge = "server".equals(mode)
                ? SERVER_BRIDGE_INSTALLED.get()
                : CLIENT_BRIDGE_INSTALLED.get();
        if (HOST_BRIDGE_TRANSFORMED.get() && bridge) {
            status("ready");
        } else if (HOST_BRIDGE_TRANSFORMED.get()) {
            status("bridge_transform_ready");
        } else if (bridge) {
            status("bridge_exposed");
        }
    }

    private static String jsonObject(Map<String, String> values) {
        StringBuilder result = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (!first) {
                result.append(',');
            }
            first = false;
            result.append('"').append(escape(entry.getKey()))
                    .append("\":\"").append(escape(entry.getValue()))
                    .append('"');
        }
        return result.append('}').toString();
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped =
                new StringBuilder(value.length() + 8);
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '\\' -> escaped.append("\\\\");
                case '"' -> escaped.append("\\\"");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < 0x20) {
                        escaped.append(String.format(
                                "\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.toString();
    }
}
