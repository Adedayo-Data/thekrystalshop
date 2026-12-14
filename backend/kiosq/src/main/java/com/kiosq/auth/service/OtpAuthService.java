package com.kiosq.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.entity.LoginCode.Purpose;
import com.kiosq.common.ApiException;
import com.kiosq.common.EmailNormalizer;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.StrictJson;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.seller.service.SellerAccountService;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Sign-in with an emailed code, and the same code check before sensitive changes ("step-up").
 *
 * <p>Asking for a code never reveals whether the email belongs to a seller: the answer and the email are the same
 * either way. A seller row is created only when a new email proves it can read its mail by sending the right code.
 * Not transactional: each step is a short call that owns its own transaction.
 */
@Service
public class OtpAuthService {

    static final String CODE_REJECTED = "That code is not right or has expired. Ask for a new one.";
    private static final int NAME_MAX = 100;

    private final LoginCodeService codes;
    private final LoginCodeSender sender;
    private final SellerRepository sellers;
    private final SellerAccountService accounts;
    private final PasswordEncoder encoder;
    private final StepUpTokenService stepUp;

    public OtpAuthService(LoginCodeService codes, LoginCodeSender sender, SellerRepository sellers,
                          SellerAccountService accounts, PasswordEncoder encoder, StepUpTokenService stepUp) {
        this.codes = codes;
        this.sender = sender;
        this.sellers = sellers;
        this.accounts = accounts;
        this.encoder = encoder;
        this.stepUp = stepUp;
    }

    /** Sends a sign-in code. Always returns normally for a well-formed email, even when a limit stopped the send. */
    public void requestLoginCode(JsonNode body) {
        String email = email(body);
        codes.issue(email, Purpose.LOGIN).ifPresent(code -> sender.send(email, code, Purpose.LOGIN));
    }

    /** Checks the code, then finds the seller or creates one. Returns the seller to start a session for. */
    public Seller verifyLoginCode(JsonNode body) {
        String email = email(body);
        String code = StrictJson.text(body.get("code")).map(String::strip).orElse("");
        if (!codes.verify(email, Purpose.LOGIN, code)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, CODE_REJECTED);
        }
        return sellers.findByEmailLower(email).orElseGet(() -> createSeller(email, StrictJson.text(body.get("ref"))
                .orElse(null)));
    }

    /** Emails a code to the signed-in seller's own address. */
    public void requestStepUpCode(UUID sellerId) {
        String email = emailOf(sellerId);
        codes.issue(email, Purpose.STEP_UP).ifPresent(code -> sender.send(email, code, Purpose.STEP_UP));
    }

    /** Checks the code and returns the short pass for sensitive changes. */
    public StepUpTokenService.Issued verifyStepUpCode(UUID sellerId, JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The request body must be a JSON object.");
        }
        String code = StrictJson.text(body.get("code")).map(String::strip).orElse("");
        if (!codes.verify(emailOf(sellerId), Purpose.STEP_UP, code)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, CODE_REJECTED);
        }
        return stepUp.issue(sellerId);
    }

    private String emailOf(UUID sellerId) {
        return sellers.findById(sellerId)
                .map(s -> s.getEmail().trim().toLowerCase(java.util.Locale.ROOT))
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Authentication is required"));
    }

    private static String email(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "The request body must be a JSON object.");
        }
        String email = EmailNormalizer.normalize(StrictJson.text(body.get("email")).orElse(null));
        if (email == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "email is not valid.");
        }
        return email;
    }

    /**
     * The seller's name is the part of the email before the @, and the store name is a placeholder the seller replaces
     * on the profile page (the same approach as Google sign-up). The random password hash can never match anything
     * typed. If another request created the same seller a moment ago, that seller is used.
     */
    private Seller createSeller(String email, String ref) {
        String local = email.substring(0, email.indexOf('@'));
        String fullName = local.length() > NAME_MAX ? local.substring(0, NAME_MAX) : local;
        String unusable = encoder.encode(UUID.randomUUID() + UUID.randomUUID().toString());
        try {
            Seller created = accounts.createWithAutoSlug(fullName, "My Kiosq", email, null, unusable);
            accounts.recordSignupSource(created.getId(), ref);
            return created;
        } catch (ApiException e) {
            if (e.getCode() == ErrorCode.CONFLICT) {
                return sellers.findByEmailLower(email).orElseThrow(() -> e);
            }
            throw e;
        }
    }
}
