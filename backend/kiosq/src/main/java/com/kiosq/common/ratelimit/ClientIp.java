package com.kiosq.common.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Client address helpers. The address always comes from {@code getRemoteAddr()}. Tomcat's
 * RemoteIpValve has already resolved the forwarded header from the trusted proxy hop, so this
 * code never reads {@code X-Forwarded-For} and a client cannot choose its own bucket.
 */
public final class ClientIp {

    private static final String UNKNOWN = "unknown";

    private ClientIp() {
    }

    public static String of(HttpServletRequest request) {
        String addr = request.getRemoteAddr();
        return addr == null || addr.isBlank() ? UNKNOWN : addr;
    }

    /** First 8 hex characters of SHA-256 of the address. Safe to log. */
    public static String hashPrefix(String ip) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((ip == null ? UNKNOWN : ip).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
