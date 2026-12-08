package com.simbaproduz.smbruntime.api.v2;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Immutable context supplied to a protocol 2 module.
 *
 * <p>The context deliberately omits {@code Instrumentation}. A module can
 * transform only through the dispatcher owned by the host, which preserves
 * signed target ownership and atomic preflight.</p>
 */
public record SMBRuntimeModuleContext(
        Path gameJar,
        SMBRuntimeMode mode,
        SMBRuntimeExecutionRoute route,
        SMBRuntimeHostServices hostServices) {

    public SMBRuntimeModuleContext {
        gameJar = Objects.requireNonNull(gameJar, "gameJar")
                .toAbsolutePath().normalize();
        mode = Objects.requireNonNull(mode, "mode");
        route = Objects.requireNonNull(route, "route");
        hostServices = Objects.requireNonNull(hostServices, "hostServices");
    }

    public boolean isClient() {
        return mode == SMBRuntimeMode.CLIENT;
    }

    public boolean isServer() {
        return mode == SMBRuntimeMode.SERVER;
    }

    public boolean isInstrumentation() {
        return route == SMBRuntimeExecutionRoute.INSTRUMENTATION;
    }

    public boolean isOffline() {
        return route == SMBRuntimeExecutionRoute.OFFLINE;
    }
}
