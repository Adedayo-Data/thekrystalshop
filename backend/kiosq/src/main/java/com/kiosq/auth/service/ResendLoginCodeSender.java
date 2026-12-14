package com.kiosq.auth.service;

import com.kiosq.auth.entity.LoginCode.Purpose;
import com.kiosq.notify.ResendClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Sends login codes through Resend. A failure is logged without the address or the code. */
@Component
public class ResendLoginCodeSender implements LoginCodeSender {

    private static final Logger log = LoggerFactory.getLogger(ResendLoginCodeSender.class);

    private final ResendClient resend;

    public ResendLoginCodeSender(ResendClient resend) {
        this.resend = resend;
    }

    @Override
    public boolean send(String email, String code, Purpose purpose) {
        ResendClient.Result result = resend.sendTransactional(email, LoginCodeEmail.subject(code),
                LoginCodeEmail.html(code, purpose), LoginCodeEmail.text(code, purpose));
        if (!result.ok()) {
            log.warn("Login code email was not sent: {}", result.detail());
        }
        return result.ok();
    }
}
