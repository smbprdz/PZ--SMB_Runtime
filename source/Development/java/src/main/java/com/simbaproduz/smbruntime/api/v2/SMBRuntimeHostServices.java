package com.simbaproduz.smbruntime.api.v2;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Closed, module-scoped services supplied by the verified Runtime host.
 *
 * <p>The interface intentionally contains no game types, instrumentation
 * authority, product bindings, renderer objects, or mutable Runtime state.
 * Implementations are owned by the host and should scope every report to the
 * module for which the instance was created.</p>
 */
public interface SMBRuntimeHostServices {
    int API_VERSION = 2;

    /** Returns the version of this host service surface. */
    int apiVersion();

    /** Computes a host-approved SHA-256 digest for a file. */
    String sha256(Path path) throws IOException;

    /** Computes a host-approved SHA-256 digest for bytes. */
    String sha256(byte[] bytes);

    /** Records a structured event in the module-scoped host report. */
    void reportEvent(String event, String... fields);

    /** Records a module-scoped error without exposing host implementation state. */
    void reportError(String code, String detail);
}
