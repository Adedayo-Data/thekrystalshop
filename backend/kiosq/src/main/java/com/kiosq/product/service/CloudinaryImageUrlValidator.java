package com.kiosq.product.service;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;

/**
 * Accepts only https://res.cloudinary.com/{cloudName}/image/upload/... URLs.
 * Pure: no Spring, no I/O.
 */
public final class CloudinaryImageUrlValidator {

    private static final int MAX_LENGTH = 2048;
    private static final String HOST = "res.cloudinary.com";

    private final String cloudName;

    public CloudinaryImageUrlValidator(String cloudName) {
        this.cloudName = cloudName;
    }

    public boolean isValid(String url) {
        if (url == null || url.isEmpty() || url.length() > MAX_LENGTH) {
            return false;
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            return false;
        }
        if (uri.isOpaque() || uri.getScheme() == null || !uri.getScheme().equalsIgnoreCase("https")) {
            return false;
        }
        if (uri.getRawFragment() != null) {
            return false;
        }
        String authority = uri.getRawAuthority();
        if (authority == null || !authority.equalsIgnoreCase(HOST)) {
            return false;
        }
        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.isEmpty() || rawPath.charAt(0) != '/'
                || rawPath.indexOf('\\') >= 0 || uri.getPath().indexOf('\\') >= 0) {
            return false;
        }
        String[] seg = rawPath.substring(1).split("/", -1);
        if (seg.length < 4) {
            return false;
        }
        if (cloudName == null || !seg[0].equals(cloudName) || !seg[1].equals("image") || !seg[2].equals("upload")) {
            return false;
        }
        for (int i = 3; i < seg.length; i++) {
            if (seg[i].isEmpty()) {
                return false;
            }
            String decoded = percentDecode(seg[i]);
            if (decoded.equals("..") || decoded.indexOf('\\') >= 0) {
                return false;
            }
        }
        return true;
    }

    /** Decodes %XX once as UTF-8. '+' stays '+'. Input is already known to be a valid URI path. */
    private static String percentDecode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length());
        byte[] raw = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length; i++) {
            if (raw[i] == '%' && i + 2 < raw.length) {
                int hi = Character.digit(raw[i + 1], 16);
                int lo = Character.digit(raw[i + 2], 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out.write(raw[i]);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
