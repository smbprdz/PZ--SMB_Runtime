package com.simbaproduz.smbruntime;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

final class SMBRuntimeHash {
    private SMBRuntimeHash() {
    }

    static String sha256(Path path) throws IOException {
        try (InputStream stream = Files.newInputStream(path)) {
            return sha256(stream);
        }
    }

    static String sha256(byte[] value) {
        return HexFormat.of().withUpperCase().formatHex(digest().digest(value));
    }

    static String sha256(InputStream stream) throws IOException {
        MessageDigest digest = digest();
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = stream.read(buffer)) >= 0) {
            if (read > 0) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().withUpperCase().formatHex(digest.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
