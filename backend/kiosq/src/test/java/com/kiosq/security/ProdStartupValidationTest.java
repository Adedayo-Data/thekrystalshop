package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.auth.JwtAuthFilter;
import com.kiosq.payment.client.FlutterwaveProperties;
import com.kiosq.payment.service.CustomerEmailAlias;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Production startup fails and names each missing variable. No Docker needed.
 * **Validates: Requirements 15.8, 15.10, 5.7**
 */
class ProdStartupValidationTest {

    @Configuration
    @EnableConfigurationProperties(FlutterwaveProperties.class)
    static class FlwConfig {
    }

    private final ApplicationContextRunner prod = new ApplicationContextRunner()
            .withUserConfiguration(FlwConfig.class)
            .withPropertyValues("spring.profiles.active=prod");

    private static final String[] GOOD = {
        "kiosq.flutterwave.secret-key=sk", "kiosq.flutterwave.webhook-secret-hash=hash",
        "kiosq.flutterwave.base-url=https://api.flutterwave.com",
        "kiosq.flutterwave.order-email-domain=usekiosq.shop"};

    @Test
    void validFlutterwaveSettingsStart() {
        prod.withPropertyValues(GOOD).run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void missingSecretKeyFailsStartupNamingTheVariable() {
        prod.withPropertyValues("kiosq.flutterwave.webhook-secret-hash=hash")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("FLW_SECRET_KEY"));
    }

    @Test
    void missingWebhookHashFailsStartupNamingTheVariable() {
        prod.withPropertyValues("kiosq.flutterwave.secret-key=sk")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("FLW_WEBHOOK_SECRET_HASH"));
    }

    @Test
    void badOrderEmailDomainFailsStartupNamingTheVariable() {
        prod.withPropertyValues("kiosq.flutterwave.secret-key=sk", "kiosq.flutterwave.webhook-secret-hash=h",
                        "kiosq.flutterwave.order-email-domain=Bad Domain!")
                .run(ctx -> assertThat(ctx).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("ORDER_EMAIL_DOMAIN"));
    }

    @Test
    void messagesNeverContainTheConfiguredValues() {
        prod.withPropertyValues("kiosq.flutterwave.secret-key=super-secret-value",
                        "kiosq.flutterwave.webhook-secret-hash=")
                .run(ctx -> assertThat(ctx.getStartupFailure().toString()).doesNotContain("super-secret-value"));
    }

    @Test
    void domainValidatorRejectsBlankAndUppercaseAndAcceptsPlain() {
        for (String bad : new String[] {null, "", "  ", "Upper.com", "a b.com", "a@b.com"}) {
            assertThatThrownBy(() -> CustomerEmailAlias.validateDomain(bad))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("ORDER_EMAIL_DOMAIN");
        }
        assertThat(CustomerEmailAlias.validateDomain("usekiosq.shop")).isEqualTo("usekiosq.shop");
    }

    @Test
    void pinKeyProviderNamesTheVariableAndNeverTheValue() {
        for (String bad : new String[] {null, "", " "}) {
            assertThatThrownBy(() -> PinEncryptionKeyProvider.parse(bad))
                    .hasMessageContaining("PIN_ENCRYPTION_KEY");
        }
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        assertThatThrownBy(() -> PinEncryptionKeyProvider.parse(shortKey))
                .hasMessageContaining("PIN_ENCRYPTION_KEY").hasMessageNotContaining(shortKey);
        assertThatThrownBy(() -> PinEncryptionKeyProvider.parse("not base64 !!!"))
                .hasMessageContaining("PIN_ENCRYPTION_KEY");
        assertThat(PinEncryptionKeyProvider.parse(Base64.getEncoder().encodeToString(new byte[32])).getEncoded())
                .hasSize(32);
    }

    @Test
    void jwtFilterRefusesMissingOrShortSecretNamingTheVariable() {
        for (String bad : new String[] {null, "", "too-short"}) {
            assertThatThrownBy(() -> new JwtAuthFilter(bad, null))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET")
                    .hasMessageNotContaining("too-short");
        }
    }
}
