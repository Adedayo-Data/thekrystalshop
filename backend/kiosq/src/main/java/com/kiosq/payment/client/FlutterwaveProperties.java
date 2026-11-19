package com.kiosq.payment.client;

import com.kiosq.payment.service.CustomerEmailAlias;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Flutterwave settings from {@code kiosq.flutterwave.*}. In the prod profile the bean also
 * validates itself at startup, naming the missing environment variable. Values are never
 * included in messages.
 */
@Component
@ConfigurationProperties(prefix = "kiosq.flutterwave")
public class FlutterwaveProperties implements EnvironmentAware {
    private boolean prod;

    @Override
    public void setEnvironment(Environment environment) {
        this.prod = environment.acceptsProfiles(Profiles.of("prod"));
    }


    public static final String SECRET_KEY_ENV = "FLW_SECRET_KEY";
    public static final String WEBHOOK_HASH_ENV = "FLW_WEBHOOK_SECRET_HASH";

    private String secretKey = "";
    private String webhookSecretHash = "";
    private String baseUrl = "https://api.flutterwave.com";
    private String orderEmailDomain = "usekiosq.shop";

    @PostConstruct
    void validateAtStartup() {
        if (prod) {
            validate();
        }
    }

    /** Fails with an {@link IllegalStateException} naming the offending environment variable. */
    public void validate() {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException(SECRET_KEY_ENV + " is missing or empty");
        }
        if (webhookSecretHash == null || webhookSecretHash.isBlank()) {
            throw new IllegalStateException(WEBHOOK_HASH_ENV + " is missing or empty");
        }
        if (baseUrl == null || !baseUrl.startsWith("http")) {
            throw new IllegalStateException("FLW_BASE_URL must be an http(s) URL");
        }
        CustomerEmailAlias.validateDomain(orderEmailDomain);
    }

    public String getSecretKey() {
        return secretKey;
    }

    public void setSecretKey(String secretKey) {
        this.secretKey = secretKey;
    }

    public String getWebhookSecretHash() {
        return webhookSecretHash;
    }

    public void setWebhookSecretHash(String webhookSecretHash) {
        this.webhookSecretHash = webhookSecretHash;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getOrderEmailDomain() {
        return orderEmailDomain;
    }

    public void setOrderEmailDomain(String orderEmailDomain) {
        this.orderEmailDomain = orderEmailDomain;
    }
}
