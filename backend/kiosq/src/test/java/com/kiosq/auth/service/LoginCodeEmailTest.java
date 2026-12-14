package com.kiosq.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.auth.entity.LoginCode.Purpose;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/** The login code email: easy to copy, safe to render, no links. No Docker needed. */
class LoginCodeEmailTest {

    @Provide
    Arbitrary<String> codes() {
        return Arbitraries.strings().numeric().ofLength(6);
    }

    @Property(tries = 200)
    void theCodeLeadsTheSubjectAndAppearsOnceAsOneUnbrokenValue(@ForAll("codes") String code) {
        assertThat(LoginCodeEmail.subject(code)).isEqualTo(code + " is your Kiosq code");

        String html = LoginCodeEmail.html(code, Purpose.LOGIN);
        // Once in the hidden preview line and once in the big box, always as six digits with nothing inside them.
        assertThat(html.split(code, -1)).hasSize(3);
        assertThat(html).contains(">" + code + "</span>").contains("user-select:all");

        String text = LoginCodeEmail.text(code, Purpose.STEP_UP);
        assertThat(text.lines()).contains(code);
    }

    @Test
    void theEmailHasNoLinksOrButtons() {
        for (Purpose purpose : Purpose.values()) {
            String html = LoginCodeEmail.html("123456", purpose).toLowerCase();
            assertThat(html).doesNotContain("<a ").doesNotContain("href").doesNotContain("<button")
                    .doesNotContain("http");
            assertThat(LoginCodeEmail.text("123456", purpose).toLowerCase()).doesNotContain("http");
        }
    }

    @Test
    void theTwoPurposesSayDifferentThingsInGeneralWords() {
        assertThat(LoginCodeEmail.html("123456", Purpose.LOGIN)).contains("Your sign-in code");
        assertThat(LoginCodeEmail.html("123456", Purpose.STEP_UP)).contains("Confirm it is you")
                .contains("payout details");
    }

    @Test
    void theEmailTellsTheReaderTheLifetimeAndWhatToDoIfTheyDidNotAsk() {
        String text = LoginCodeEmail.text("123456", Purpose.LOGIN);
        assertThat(text).contains("10 minutes").contains("Did not ask for this? Ignore this email")
                .contains("never ask you for this code");
    }

    @Test
    void aCodeThatIsNotSixDigitsIsRefusedSoNoMarkupCanGetIn() {
        for (String bad : new String[] {"12345", "1234567", "12345a", "<b>123", "", null}) {
            assertThatThrownBy(() -> LoginCodeEmail.html(bad, Purpose.LOGIN))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> LoginCodeEmail.subject(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
