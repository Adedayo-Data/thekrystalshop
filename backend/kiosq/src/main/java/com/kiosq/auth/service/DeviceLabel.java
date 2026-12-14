package com.kiosq.auth.service;

import java.util.Locale;

/** A short label such as "Android, Chrome" built from the User-Agent, so a seller can tell their devices apart later. */
final class DeviceLabel {

    private static final int MAX = 80;

    private DeviceLabel() {
    }

    static String from(String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        String ua = userAgent.toLowerCase(Locale.ROOT);
        String os = ua.contains("android") ? "Android"
                : ua.contains("iphone") || ua.contains("ipad") ? "iPhone or iPad"
                : ua.contains("windows") ? "Windows"
                : ua.contains("mac os") ? "Mac"
                : ua.contains("linux") ? "Linux" : "Other device";
        String browser = ua.contains("edg/") ? "Edge"
                : ua.contains("opr/") || ua.contains("opera") ? "Opera"
                : ua.contains("firefox") || ua.contains("fxios") ? "Firefox"
                : ua.contains("chrome") || ua.contains("crios") ? "Chrome"
                : ua.contains("safari") ? "Safari" : "browser";
        String label = os + ", " + browser;
        return label.length() > MAX ? label.substring(0, MAX) : label;
    }
}
