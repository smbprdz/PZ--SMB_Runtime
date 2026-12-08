package com.simbaproduz.smbruntime.api.v2;

import java.util.Set;

/**
 * Closed protocol 2 leaf-module boundary.
 *
 * <p>The host creates a module, calls {@link #prepare(SMBRuntimeModuleContext)}
 * for preflight, installs only the approved output of
 * {@link #transformClass(String, byte[])}, and then calls
 * {@link #activate(SMBRuntimeModuleContext)}. Implementations must not perform
 * external work from their constructor and must not retain or mutate the
 * supplied byte array.</p>
 */
public interface SMBRuntimeModule {
    /** Stable reverse-DNS identity, equal to the signed manifest moduleId. */
    String moduleId();

    /**
     * Exact internal JVM class names owned by this module.
     *
     * <p>Runtime-ABI modules return an empty set. The host compares this set
     * with the signed manifest before invoking any lifecycle method.</p>
     */
    Set<String> targetClasses();

    /**
     * Performs side-effect-free preparation before any class is transformed.
     */
    void prepare(SMBRuntimeModuleContext context) throws Exception;

    /**
     * Produces bytes for one target already approved by the host.
     *
     * @param internalName JVM internal class name using {@code '/'} separators
     * @param original original class bytes; the implementation must not mutate
     *        this array
     * @return transformed bytes, or {@code null} to preserve the original
     */
    byte[] transformClass(String internalName, byte[] original)
            throws Exception;

    /**
     * Completes host lifecycle activation after all declared outputs pass
     * preflight. This does not imply that product behavior is enabled. A leaf
     * discovered on disk must remain inert until its enabled mod explicitly
     * calls the generic activation gate.
     */
    void activate(SMBRuntimeModuleContext context) throws Exception;

    /**
     * Position of this module in the per-target chain, read only when the
     * signed descriptor advertises the {@code modules.chain.v1} capability.
     * Lower values transform first; equal values fall back to moduleId order.
     * A module without that capability is a legacy owner: it always receives
     * the original game bytes, runs before every chain member and never
     * shares a target with another legacy owner.
     */
    default int chainOrder() {
        return 0;
    }

    /**
     * Whether this module accepts bytes already transformed by an earlier
     * module of the same target chain. A descriptor that advertises
     * {@code modules.chain.v1} must be backed by an implementation that
     * returns {@code true}; otherwise the host rejects the module.
     */
    default boolean acceptsTransformedInput() {
        return false;
    }

    /** Optional Lua exposure hook invoked only after activation. */
    default void exposeLua(Object exposer) throws Exception {
    }

    /** Optional leaf-controlled activation gate for generic diagnostics. */
    default boolean setEnabled(boolean enabled, String source) throws Exception {
        return false;
    }

    /** Current activation state for generic diagnostics. */
    default boolean isEnabled() {
        return false;
    }
}
