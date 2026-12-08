package com.simbaproduz.smbruntime.bootstrap;

/**
 * Test stand-in for the bootstrap trust anchor. The chain target-source test
 * sets the key to an ephemeral Ed25519 key it generates in memory; nothing
 * here is ever packaged with the Runtime.
 */
public final class SMBRuntimeBootstrapTrust {
    static String RELEASE_PUBLIC_KEY_X509_BASE64 = "__unset__";

    private SMBRuntimeBootstrapTrust() {
    }
}
