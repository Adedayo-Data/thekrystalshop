package com.kiosq.support.controller;

import com.kiosq.common.ApiException;
import com.kiosq.common.EmailNormalizer;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.PhoneNormalizer;
import com.kiosq.notify.SupportMailer;
import com.kiosq.support.dto.ContactRequest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Public contact form. Rate limited by IP. Sends one email to the support inbox. */
@RestController
@RequestMapping("/api/v1/contact")
public class ContactController {

    private static final int NAME_MAX = 100;
    private static final int CONTACT_MAX = 120;
    private static final int MESSAGE_MIN = 10;
    private static final int MESSAGE_MAX = 2000;

    private final SupportMailer mailer;

    public ContactController(SupportMailer mailer) {
        this.mailer = mailer;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void send(@RequestBody ContactRequest body) {
        if (body == null) {
            throw invalid("The request is not valid.");
        }
        // A bot filled the hidden field. Pretend it worked and send nothing.
        if (body.website() != null && !body.website().isBlank()) {
            return;
        }
        String name = clean(body.name());
        String contact = clean(body.contact());
        String message = body.message() == null ? "" : body.message().strip();
        if (name.length() > NAME_MAX) {
            throw invalid("name must be at most 100 characters.");
        }
        if (contact.isEmpty() || contact.length() > CONTACT_MAX) {
            throw invalid("contact must be an email address or a phone number.");
        }
        String email = EmailNormalizer.normalize(contact);
        if (email == null && PhoneNormalizer.normalize(contact) == null) {
            throw invalid("contact must be an email address or a phone number.");
        }
        int length = message.codePointCount(0, message.length());
        if (length < MESSAGE_MIN || length > MESSAGE_MAX) {
            throw invalid("message must be 10 to 2000 characters.");
        }
        mailer.send(name, contact, email, orderIdOrNull(body.orderId()), message);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    /** Keeps the order number only when it is a real UUID. Anything else is dropped, not an error. */
    private static String orderIdOrNull(String raw) {
        try {
            return raw == null || raw.isBlank() ? null : UUID.fromString(raw.strip()).toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_ERROR, message);
    }
}
