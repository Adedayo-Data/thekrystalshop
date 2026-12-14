package com.kiosq.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.common.ApiException;
import com.kiosq.common.EmailNormalizer;
import com.kiosq.common.ErrorCode;
import com.kiosq.seller.dto.SellerProfile;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.seller.service.SellerAccountService;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Google sign-in with the server-side authorization code flow. No Google script runs in the browser, so the strict
 * CSP is unchanged. The browser never sees a Kiosq JWT in a URL: the callback hands the frontend a one-time code
 * that lives 60 seconds in memory and is exchanged for the JWT by a POST. Only a Google account whose email is
 * verified is accepted. Tokens and secrets are never logged.
 */
@Service
public class GoogleAuthService {

    private static final URI TOKEN_URI = URI.create("https://oauth2.googleapis.com/token");
    private static final URI USERINFO_URI = URI.create("https://openidconnect.googleapis.com/v1/userinfo");
    private static final Duration CODE_TTL = Duration.ofSeconds(60);
    private static final int NAME_MAX = 100;

    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final SellerRepository sellers;
    private final SellerAccountService accounts;
    private final PasswordEncoder encoder;
    private final JwtIssuer jwt;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final SecureRandom random = new SecureRandom();
    private final Map<String, PendingLogin> codes = new ConcurrentHashMap<>();

    private record PendingLogin(UUID sellerId, Instant expiresAt) {
    }

    public GoogleAuthService(@Value("${kiosq.google.client-id:}") String clientId,
                             @Value("${kiosq.google.client-secret:}") String clientSecret,
                             @Value("${kiosq.google.redirect-uri:}") String redirectUri,
                             SellerRepository sellers, SellerAccountService accounts, PasswordEncoder encoder,
                             JwtIssuer jwt, ObjectMapper mapper) {
        this.clientId = clientId.trim();
        this.clientSecret = clientSecret.trim();
        this.redirectUri = redirectUri.trim();
        this.sellers = sellers;
        this.accounts = accounts;
        this.encoder = encoder;
        this.jwt = jwt;
        this.mapper = mapper;
    }

    public boolean enabled() {
        return !clientId.isEmpty() && !clientSecret.isEmpty() && !redirectUri.isEmpty();
    }

    public String newState() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String authorizeUrl(String state) {
        return "https://accounts.google.com/o/oauth2/v2/auth"
                + "?client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(redirectUri)
                + "&response_type=code"
                + "&scope=" + enc("openid email profile")
                + "&state=" + enc(state)
                + "&prompt=select_account";
    }

    /** Exchanges Google's code, finds or creates the seller and returns a one-time code for the frontend. */
    public String completeLogin(String googleCode, String ref) {
        JsonNode token = postForm(TOKEN_URI, "code=" + enc(googleCode)
                + "&client_id=" + enc(clientId)
                + "&client_secret=" + enc(clientSecret)
                + "&redirect_uri=" + enc(redirectUri)
                + "&grant_type=authorization_code");
        String accessToken = token.path("access_token").asText("");
        if (accessToken.isEmpty()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in failed.");
        }
        JsonNode info = get(USERINFO_URI, accessToken);
        String email = EmailNormalizer.normalize(info.path("email").asText(""));
        if (email == null || !info.path("email_verified").asBoolean(false)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in failed.");
        }
        Seller seller = sellers.findByEmailLower(email).orElseGet(() -> {
            Seller created = create(email, info.path("name").asText(""), info.path("given_name").asText(""));
            accounts.recordSignupSource(created.getId(), ref);
            return created;
        });
        return issueCode(seller.getId());
    }

    /** Single use. Returns the same response shape as password login. */
    public SellerAuthResponse exchange(String code) {
        PendingLogin pending = code == null ? null : codes.remove(code);
        if (pending == null || pending.expiresAt().isBefore(Instant.now())) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in expired. Try again.");
        }
        Seller seller = sellers.findById(pending.sellerId())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in failed."));
        JwtIssuer.Issued issued = jwt.issueWithExpiry(seller.getId(), JwtIssuer.Role.SELLER);
        return SellerAuthResponse.of(issued.token(), issued.expiresAt(), SellerProfile.from(seller));
    }

    /**
     * The seller's own name is the Google name. The store name is a placeholder, "{first name} Kiosq", so a personal
     * full name is not put on a public store page. The seller is asked to choose the real one on the profile page.
     */
    private Seller create(String email, String googleName, String givenName) {
        String fullName = googleName.strip();
        if (fullName.isEmpty()) {
            fullName = email.substring(0, email.indexOf('@'));
        }
        if (fullName.length() > NAME_MAX) {
            fullName = fullName.substring(0, NAME_MAX);
        }
        String first = givenName.strip();
        String storeName = first.isEmpty() ? "My Kiosq" : first + " Kiosq";
        if (storeName.length() > NAME_MAX) {
            storeName = storeName.substring(0, NAME_MAX);
        }
        // No password exists for this account. The random hash can never match a typed password.
        String unusable = encoder.encode(UUID.randomUUID() + UUID.randomUUID().toString());
        return accounts.createWithAutoSlug(fullName, storeName, email, null, unusable);
    }

    private String issueCode(UUID sellerId) {
        Instant now = Instant.now();
        codes.values().removeIf(p -> p.expiresAt().isBefore(now));
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        codes.put(code, new PendingLogin(sellerId, now.plus(CODE_TTL)));
        return code;
    }

    private JsonNode postForm(URI uri, String body) {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        return send(request);
    }

    private JsonNode get(URI uri, String bearer) {
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + bearer).GET().build();
        return send(request);
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in failed.");
            }
            return mapper.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in failed.");
        } catch (IOException e) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Google sign-in failed.");
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
