package com.example.zalo.common.util;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class FileDigests {
    private FileDigests() { }

    public static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
