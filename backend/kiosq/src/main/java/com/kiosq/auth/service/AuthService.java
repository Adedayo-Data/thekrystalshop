package com.kiosq.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.auth.dto.AdminAuthResponse;
import com.kiosq.auth.dto.AdminProfile;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.auth.entity.Admin;
import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.common.ApiException;
import com.kiosq.common.EmailNormalizer;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.PhoneNormalizer;
import com.kiosq.common.StrictJson;
import com.kiosq.common.ratelimit.LoginIdentifierKey;
import com.kiosq.common.ratelimit.LoginThrottle;
import com.kiosq.common.ratelimit.LoginThrottle.Realm;
import com.kiosq.common.ratelimit.RateLimitedException;
import com.kiosq.seller.dto.SellerProfile;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.seller.service.SellerAccountService;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Register and login. Not transactional: the write transaction lives inside {@link SellerAccountService#create},
 * and the lookups are short repository calls, so BCrypt never runs inside a database transaction.
 * Nothing here logs passwords, hashes or JWTs.
 */
@Service
public class AuthService {

    static final String LOGIN_FAILED = "The login details are not correct.";
    private static final int NAME_MAX = 100;
    private static final int PHONE_INPUT_MAX = 30;
    private static final int LOGIN_FIELD_MAX = 254;

    private final SellerAccountService accounts;
    private final SellerRepository sellers;
    private final AdminRepository admins;
    private final PasswordEncoder encoder;
    private final JwtIssuer jwt;
    private final LoginThrottle throttle;
    private final String dummyHash;

    public AuthService(SellerAccountService accounts, SellerRepository sellers, AdminRepository admins,
                       PasswordEncoder encoder, JwtIssuer jwt, LoginThrottle throttle) {
        this.accounts = accounts;
        this.sellers = sellers;
        this.admins = admins;
        this.encoder = encoder;
        this.jwt = jwt;
        this.throttle = throttle;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    /** Not transactional on purpose. Returns the data for a 201. */
    public SellerAuthResponse register(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("The request body must be a JSON object.");
        }
        String fullName = name(body, "fullName");
        String storeName = name(body, "storeName");
        String email = EmailNormalizer.normalize(
                StrictJson.text(body.get("email")).orElseThrow(() -> invalid("email is not valid.")));
        if (email == null) {
            throw invalid("email is not valid.");
        }
        String rawPhone = StrictJson.text(body.get("whatsappPhone"))
                .filter(p -> p.length() <= PHONE_INPUT_MAX)
                .orElseThrow(() -> invalid("whatsappPhone is not valid."));
        String phone = PhoneNormalizer.normalize(rawPhone);
        if (phone == null) {
            throw invalid("whatsappPhone is not valid.");
        }
        String password = StrictJson.text(body.get("password")).orElse(null);
        if (!PasswordRules.validForRegistration(password)) {
            throw invalid("password must be at least 8 characters and at most 72 bytes.");
        }

        if (sellers.findByEmailLower(email).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "An account with this email already exists (email).");
        }
        if (sellers.findByWhatsappPhone(phone).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT,
                    "This WhatsApp number is already used by another account (whatsappPhone).");
        }

        Seller seller = accounts.create(fullName, storeName, email, phone, encoder.encode(password));
        String ref = StrictJson.text(body.get("ref")).orElse(null);
        if (com.kiosq.common.SignupSource.clean(ref) != null) {
            accounts.recordSignupSource(seller.getId(), ref);
        }
        return sellerResponse(seller);
    }

    public SellerAuthResponse loginSeller(JsonNode body) {
        Credentials c = Credentials.parse(body, "identifier");
        String key = LoginIdentifierKey.seller(c.login());
        return throttled(Realm.SELLER, key, () -> {
            Optional<Seller> found = findSeller(c.login());
            boolean ok = verify(c.password(), found.map(Seller::getPasswordHash));
            if (!ok) {
                return null;
            }
            Seller s = found.get();
            return sellerResponse(s);
        });
    }

    private SellerAuthResponse sellerResponse(Seller seller) {
        JwtIssuer.Issued issued = jwt.issueWithExpiry(seller.getId(), JwtIssuer.Role.SELLER);
        return SellerAuthResponse.of(issued.token(), issued.expiresAt(), SellerProfile.from(seller));
    }

    public AdminAuthResponse loginAdmin(JsonNode body) {
        Credentials c = Credentials.parse(body, "email");
        String key = LoginIdentifierKey.admin(c.login());
        return throttled(Realm.ADMIN, key, () -> {
            Optional<Admin> found = admins.findByEmailLower(c.login().toLowerCase(Locale.ROOT));
            boolean ok = verify(c.password(), found.map(Admin::getPasswordHash));
            if (!ok) {
                return null;
            }
            Admin a = found.get();
            return AdminAuthResponse.of(jwt.issue(a.getId(), JwtIssuer.Role.ADMIN), AdminProfile.from(a));
        });
    }

    /**
     * Reserves before any lookup. The attempt operation returns null for a 401 (allowance stays consumed), a value
     * for success (allowance cleared), or throws for anything else (allowance refunded).
     */
    private <T> T throttled(Realm realm, String key, Supplier<T> attempt) {
        LoginThrottle.Reservation r = throttle.reserve(realm, key);
        if (!r.allowed()) {
            throw new RateLimitedException(r.retryAfterSeconds());
        }
        T result;
        try {
            result = attempt.get();
        } catch (RuntimeException | Error e) {
            throttle.refund(r);
            throw e;
        }
        if (result == null) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, LOGIN_FAILED);
        }
        throttle.clear(r);
        return result;
    }

    private Optional<Seller> findSeller(String identifier) {
        if (identifier.indexOf('@') >= 0) {
            return sellers.findByEmailLower(identifier.toLowerCase(Locale.ROOT));
        }
        String phone = PhoneNormalizer.normalize(identifier);
        return phone == null ? Optional.empty() : sellers.findByWhatsappPhone(phone);
    }

    /** Exactly one BCrypt comparison. Passwords over 72 bytes never reach BCrypt as the real hash. */
    private boolean verify(String password, Optional<String> realHash) {
        boolean tooLong = password.getBytes(StandardCharsets.UTF_8).length > PasswordRules.MAX_BYTES;
        boolean useReal = realHash.isPresent() && !tooLong;
        boolean matches = encoder.matches(password, useReal ? realHash.get() : dummyHash);
        return useReal && matches;
    }

    private static String name(JsonNode body, String field) {
        String value = StrictJson.text(body.get(field)).map(String::strip).orElse("");
        int length = value.codePointCount(0, value.length());
        if (length < 1 || length > NAME_MAX) {
            throw invalid(field + " must be 1 to 100 characters.");
        }
        return value;
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_ERROR, message);
    }

    /** Validated login input. The password is kept exactly as sent; the login field is trimmed. */
    private record Credentials(String login, String password) {

        static Credentials parse(JsonNode body, String loginField) {
            if (body == null || !body.isObject()) {
                throw invalid("The request body must be a JSON object.");
            }
            String login = StrictJson.text(body.get(loginField)).map(String::strip).orElse("");
            if (login.isEmpty() || login.length() > LOGIN_FIELD_MAX) {
                throw invalid(loginField + " is not valid.");
            }
            String password = StrictJson.text(body.get("password")).orElse("");
            if (password.isBlank() || password.length() > LOGIN_FIELD_MAX) {
                throw invalid("password is not valid.");
            }
            return new Credentials(login, password);
        }
    }
}
