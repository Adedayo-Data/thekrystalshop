package com.kiosq.payment.service;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Generated per-order customer email sent to Flutterwave. Not a real inbox.
 * Always computed from the stored order id, never from client input.
 */
public final class CustomerEmailAlias {

    private static final Pattern DOMAIN_PATTERN = Pattern.compile("^[a-z0-9.-]+$");

    private CustomerEmailAlias() {
    }

    /** First 12 lowercase hex characters of the UUID without hyphens. */
    public static String shortId(UUID orderId) {
        return orderId.toString().replace("-", "").substring(0, 12).toLowerCase(Locale.ROOT);
    }

    /** order-{shortId}@{domain} */
    public static String forOrder(UUID orderId, String domain) {
        return "order-" + shortId(orderId) + "@" + domain;
    }

    /**
     * Fails startup when the domain is blank or does not match ^[a-z0-9.-]+$.
     *
     * @return the domain, unchanged, when valid
     */
    public static String validateDomain(String domain) {
        if (domain == null || domain.isBlank() || !DOMAIN_PATTERN.matcher(domain).matches()) {
            throw new IllegalStateException(
                    "Invalid or missing environment variable ORDER_EMAIL_DOMAIN: must be non-blank and match ^[a-z0-9.-]+$");
        }
        return domain;
    }
}
