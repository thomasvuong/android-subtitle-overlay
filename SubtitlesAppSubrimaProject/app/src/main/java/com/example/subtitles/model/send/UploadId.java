package com.example.subtitles.model.send;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/** One id per send: retries of that send reuse it, a new send of the same session gets a new one. */
public final class UploadId {

    private static final int HEX_CHARS = 16;

    private UploadId() {}

    public static String newFor(String sessionId) {
        return of(sessionId, UUID.randomUUID().toString());
    }

    static String of(String sessionId, String salt) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((sessionId + salt).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder("s-");
            for (int i = 0; i < HEX_CHARS / 2; i++) hex.append(String.format("%02x", hash[i]));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
