package com.simbaproduz.smbruntime.api.v2;

/**
 * Execution mode selected by the verified host.
 *
 * <p>A module must declare the mode in its signed manifest. The host never
 * infers a mode from the execution route or from the presence of game
 * classes.</p>
 */
public enum SMBRuntimeMode {
    CLIENT,
    SERVER
}
