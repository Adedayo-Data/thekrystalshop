package com.kiosq.payment.controller;

import com.kiosq.payment.service.WebhookService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Receives Flutterwave webhooks. Takes the raw body so the signature is checked before any parsing. */
@RestController
@RequestMapping("/api/v1/webhooks")
public class WebhookController {

    private final WebhookService service;

    public WebhookController(WebhookService service) {
        this.service = service;
    }

    @PostMapping("/flutterwave")
    public ResponseEntity<Void> flutterwave(
            @RequestHeader(value = "verif-hash", required = false) String signature,
            @RequestBody(required = false) String rawBody) {
        service.handle(signature, rawBody);
        return ResponseEntity.ok().build();
    }
}
