package com.kiosq.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

/** Startup checks for OTP_HMAC_KEY and the device label. No Docker needed. */
class OtpKeyAndDeviceLabelTest {

    @Test
    void aKeyOf32OrMoreRandomBytesIsAccepted() {
        assertThat(LoginCodeService.parseKey(Base64.getEncoder().encodeToString(new byte[32]))).hasSize(32);
        assertThat(LoginCodeService.parseKey(Base64.getEncoder().encodeToString(new byte[48]))).hasSize(48);
    }

    @Test
    void aMissingShortOrBrokenKeyFailsStartupNamingTheVariableButNeverItsValue() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        for (String bad : new String[] {null, "", "   ", "not base64!!", shortKey}) {
            assertThatThrownBy(() -> LoginCodeService.parseKey(bad))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("OTP_HMAC_KEY")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(shortKey));
        }
    }

    @Test
    void deviceLabelsAreShortAndReadable() {
        assertThat(DeviceLabel.from("Mozilla/5.0 (Linux; Android 14; SM-A546B) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"))
                .isEqualTo("Android, Chrome");
        assertThat(DeviceLabel.from("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605 Version/17 Mobile Safari/604"))
                .isEqualTo("iPhone or iPad, Safari");
        assertThat(DeviceLabel.from(null)).isNull();
        assertThat(DeviceLabel.from("   ")).isNull();
        assertThat(DeviceLabel.from("x".repeat(500))).hasSizeLessThanOrEqualTo(80);
    }
}
