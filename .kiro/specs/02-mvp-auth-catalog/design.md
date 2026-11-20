# Design Document

## Overview

This design adds the account, catalog and abuse-protection layer on top of the existing escrow core. It implements `requirements.md` in this folder and follows the steering files (`product.md`, `tech.md`, `structure.md`, `security.md`, `escrow-rules.md`). It extends the code that exists under `backend/kiosq/src/main/java/com/kiosq`. It does not add parallel classes where one already exists.

What the existing code already gives us (read before designing):

| Existing piece | What this design does with it |
|---|---|
| `JwtAuthFilter` (HMAC key from `kiosq.security.jwt-secret`, reads `sub` as UUID and `role` as `SELLER` or `ADMIN`, verifies `exp` through jjwt) | Unchanged. A new `JwtIssuer` signs tokens with the same key and the same two claims. |
| `PrincipalResolver` (role to exactly one table) | Unchanged. |
| `SecurityConfig` (stateless chain, `denyAll` fallback, JSON 401/403 entry points) | Gains `/api/v1/auth/**` as public (it is **not** public today, so it falls into `denyAll`) and one new filter, `RateLimitFilter`. `POST /api/v1/orders/{id}/recover-token` is already covered by `requestMatchers("/api/v1/orders", "/api/v1/orders/**").permitAll()`. |
| `ErrorCode`, `ApiException` (its `defaultMessage` is an exhaustive `switch`), `GlobalExceptionHandler`, `ErrorResponse` | Two codes added (`PRODUCT_LIMIT_EXCEEDED` 422, `RATE_LIMITED` 429). The handler gains one method for `RateLimitedException` (the `Retry-After` header on login 429s); `handleApi` is unchanged. |
| `OrderService.normalizePhone` (package-private static; used by `TokenServiceTest`) | Logic moves to `common.PhoneNormalizer`. `OrderService.normalizePhone` stays as a one-line delegate so no existing test changes. |
| `TokenService.issue()` / `hash()` / `matches()` | Reused by token recovery. |
| `OrderRepository.findByIdForUpdate`, `AuditService.record(...)`, `Actor.buyer()` | Reused by token recovery. |
| `Seller`, `Admin`, `Product`, `Order` entities, `SellerRepository`, `AdminRepository`, `ProductRepository` | Extended with a few fields and finder methods. `Order` gets one method to replace the token hash. |
| `FeeProperties.maxOrderKobo` (default 5,000,000) | Used for the product price cap (Max_Order_Kobo). |
| `AbstractPostgresIT` (shared Testcontainers Postgres, `DynamicPropertySource`) and `EnvExampleTest` (every `${VAR` in `application.properties` must be named in `.env.example`) | Extended, never weakened. |

Key design choices, each with its reason:

| Decision | Reason |
|---|---|
| `JwtIssuer` builds tokens with `Jwts.builder().subject(id).claim("role", role).issuedAt().expiration()` and the same `Keys.hmacShaKeyFor(secret bytes)` key as `JwtAuthFilter`. TTLs come from `JWT_SELLER_TTL` and `JWT_ADMIN_TTL`, parsed with `Duration.parse` and checked at startup. | Requirements 2.7 to 2.9. The filter is not touched, so its semantics cannot change (13.5). |
| BCrypt through one `PasswordEncoder` bean (`BCryptPasswordEncoder(10)`). Passwords are limited to 72 **UTF-8 bytes**, not characters. | BCrypt ignores everything after byte 72. Counting characters would let a multi-byte password be silently truncated. A Valid_Password is at least 8 characters and at most 72 UTF-8 bytes everywhere (registration, seeder, tests), exactly as in Requirements 1.5, 3.6 and 14.14. |
| A separate `LoginThrottle` in `common.ratelimit` counts failed logins per identifier. It is called from `AuthService`, not from the servlet filter. | The key is the login identifier, which is in the request body. `RateLimitFilter` must never read bodies (16.9, 16.10). The component sits beside `BucketStore` because it shares the configuration prefix, the memory bounds and the eviction code, and it is not in `auth` so that `common` does not depend on `auth`. Requirements 2.14, 16.18 to 16.26. |
| `RateLimitedException extends ApiException` carries `retryAfterSeconds`, and `GlobalExceptionHandler` gets one more handler that adds the `Retry-After` header. | `ApiException` cannot carry headers today. A subclass keeps every existing `throw new ApiException(...)` and the exhaustive `defaultMessage` switch untouched, and the new handler is more specific than `handleApi`, so Spring picks it. |
| Registration and profile writes run inside a `TransactionTemplate` with `saveAndFlush`. The `DataIntegrityViolationException` is caught **outside** the transaction and mapped to `CONFLICT` by constraint name. | A unique violation must surface before the controller returns, and a transaction that has seen a constraint error cannot be reused. Requirements 1.7 to 1.9, 4.5. |
| Login compares against a dummy BCrypt hash when the account does not exist, and returns one identical 401 body in both failure cases. BCrypt runs outside any database transaction. | Requirements 2.3, 2.4. No connection is held during the roughly 100 ms hash. |
| The initial admin seed runs in one transaction that first takes `pg_advisory_xact_lock`, then checks `admins` is empty, then inserts with `ON CONFLICT (email) DO NOTHING`. | Serialises two instances that start together, even if their environment differs. Requirement 3.3. |
| Kobo fields and `active` are read as `JsonNode` and checked with `isIntegralNumber()` / `isBoolean()`. No global Jackson feature is changed. | Requirement 6.4 rejects decimals, strings and exponents. A global change to coercion would alter every existing endpoint (13.7). |
| Seller order list, seller order detail and the dashboard are plain SQL through `JdbcTemplate`, mapped straight to record DTOs. | The SQL is exact and reviewable. The same classes run in jqwik tests against Testcontainers without a Spring context. The PIN columns are never selected, so seller code cannot leak them. |
| The `RateLimitFilter` is added inside the Spring Security chain **after** `CorsFilter` and before `JwtAuthFilter`. | It still runs before authentication and body parsing (16.10). Running after `CorsFilter` means the 429 response carries the CORS headers, so the browser lets the frontend read it (13.9). Spring's `StrictHttpFirewall` has also already rejected `//`, `;` and encoded-slash path tricks, so a path cannot dodge a rule. |
| V2 adds a `BEFORE INSERT` trigger that fills a null `store_name` from `display_name`. | Seven existing integration test classes insert sellers with raw SQL that has no `store_name`. With `NOT NULL` and no default they would all fail. The trigger keeps `NOT NULL` enforced (4.2) and the existing tests untouched (13.7). Application code always sets `store_name` explicitly. |
| `OrderView` and `PublicProductView` get new components appended at the end, and keep a secondary constructor with the old arguments. `OrderViewService` keeps its 4-argument constructor. | Three call sites in existing tests use `new OrderViewService(orders, tokens, null, pins)`, and `ResponseFormatPropertyTest` builds `OrderView` and `PublicProductView` directly. They compile and pass without edits. |

Frontend notes (informational only, no backend work): the receipt link is `/orders/{id}#t=<token>` (approved). The frontend saves the token and strips it from the address bar with `history.replaceState`. All money fields stay integer kobo in the API, and `formatNaira(kobo)` is a frontend-only helper.

## Architecture

### Packages (package by feature under `com.kiosq`)

New code sits in the existing feature packages. `common` gets the shared normalisers and the rate-limit sub-package.

```
com.kiosq
  common/
    PhoneNormalizer, EmailNormalizer, StrictJson            // pure helpers
    PasswordConfig                                          // PasswordEncoder bean
    ratelimit/ RateLimitFilter, RateLimitService, RateLimitRule, RateLimitProperties,
               TokenBucket, BoundedStore, BucketStore, ClientIp (small helper),
               LoginThrottle, LoginIdentifierKey
    RateLimitedException (extends ApiException, carries Retry-After)
    ErrorCode (+2 codes), ApiException (+2 messages), GlobalExceptionHandler (+1 handler), SecurityConfig (modified)
  auth/
    controller/ AuthController
    service/    AuthService, JwtIssuer, InitialAdminSeeder, InitialAdminSeedPlan, PasswordRules
    dto/        SellerAuthResponse, AdminAuthResponse, AdminProfile   (request bodies are read as JsonNode)
  seller/
    controller/ SellerProfileController, SellerDashboardController
    service/    SellerAccountService (create + profile update), SellerProfileService, DashboardService
    repository/ SellerRepository (+finders), DashboardQueryRepository (JdbcTemplate)
    dto/        SellerProfile, DashboardSummary
    entity/     Seller (+storeName, whatsappPhone)
  product/
    controller/ SellerProductController, ProductController (unchanged)
    service/    SellerProductService, ProductInputValidator, CloudinaryImageUrlValidator,
                CloudinaryProperties, ProductService (public view now joins the store name)
    dto/        SellerProductView, ValidatedProduct, PublicProductView (+sellerStoreName)
  order/
    controller/ SellerOrderQueryController, OrderTokenRecoveryController
    service/    SellerOrderQueryService, RecoverTokenService, OrderViewService (enriched)
    repository/ SellerOrderQueryRepository (JdbcTemplate), OrderRepository (unchanged)
    dto/        SellerOrderSummary, SellerOrderDetail, RecoverTokenResponse, OrderView (+3 components)
```

The dashboard lives in `seller` (it is a seller-facing feature that reads only the seller's own rows). Everything that touches `orders` for writing still goes through `OrderStateMachine`. The new code only reads `orders`, except token recovery, which replaces the token hash and never touches `state`.

### Component diagram

```mermaid
flowchart LR
    subgraph Web["Spring Security chain (stateless)"]
        CORS[CorsFilter] --> RL[RateLimitFilter]
        RL --> JWT[JwtAuthFilter]
        JWT --> AUTHZ[authorizeHttpRequests]
    end
    AUTHZ --> AC[AuthController]
    AUTHZ --> SPC[SellerProfileController]
    AUTHZ --> SPR[SellerProductController]
    AUTHZ --> SOQ[SellerOrderQueryController]
    AUTHZ --> SDC[SellerDashboardController]
    AUTHZ --> OTR[OrderTokenRecoveryController]
    AUTHZ --> PUB[ProductController / OrderController]

    AC --> AS[AuthService]
    AS --> LT[LoginThrottle]
    AS --> JI[JwtIssuer]
    AS --> PE[PasswordEncoder BCrypt 10]
    AS --> SA[SellerAccountService]
    SPC --> SA
    SPR --> SPS[SellerProductService]
    SPS --> PIV[ProductInputValidator]
    PIV --> CIV[CloudinaryImageUrlValidator]
    SOQ --> SOQS[SellerOrderQueryService]
    SOQS --> SOQR[(SellerOrderQueryRepository - SQL)]
    SDC --> DS[DashboardService]
    DS --> DQR[(DashboardQueryRepository - SQL)]
    OTR --> RTS[RecoverTokenService]
    RTS --> TS[TokenService]
    RTS --> AUD[AuditService]
    RTS --> OR[(OrderRepository.findByIdForUpdate)]
    SA --> SR[(SellerRepository)]
    SPS --> PR[(ProductRepository)]
    SEED[InitialAdminSeeder ApplicationRunner] --> DB[(PostgreSQL)]
```

### Request pipeline for a rate-limited path

```mermaid
sequenceDiagram
    participant B as Browser
    participant T as Tomcat RemoteIpValve
    participant C as CorsFilter
    participant R as RateLimitFilter
    participant J as JwtAuthFilter
    participant H as Controller
    B->>T: POST /api/v1/auth/login
    T->>T: getRemoteAddr() = real client (internal proxy hops stripped)
    T->>C: request
    C->>C: add CORS headers for the allowed origin
    C->>R: request
    R->>R: match rule, build keys, consume tokens
    alt bucket empty or store full
        R-->>B: 429 RATE_LIMITED, Retry-After (body never read)
    else admitted
        R->>J: request
        J->>H: request
        H-->>B: response
    end
```

### Token recovery sequence

```mermaid
sequenceDiagram
    participant B as Buyer
    participant R as RateLimitFilter
    participant C as OrderTokenRecoveryController
    participant S as RecoverTokenService
    participant DB as PostgreSQL
    B->>R: POST /api/v1/orders/{id}/recover-token {buyerPhone}
    R->>R: consume 1 IP token and 1 order-id token (every attempt)
    R->>C: admitted
    C->>C: body must be an object with a valid Nigerian buyerPhone, else 400
    C->>S: recover(rawId, normalisedPhone)
    S->>DB: BEGIN; SELECT order FOR UPDATE (skipped for a malformed id)
    S->>S: constant-time compare of phones (stored phone, or a dummy value when no order)
    S->>S: THEN check state against RECOVERY_ALLOWED_STATES (CREATED, DELIVERED, DISPUTED)
    alt no order, bad id, phone differs, or state is PAID, DISPATCHED, RELEASABLE, PAID_OUT, REFUNDED, EXPIRED, CANCELLED
        S-->>B: 403 FORBIDDEN (one identical body, no write, no audit, no rotation)
    else phone matches and state allowed
        S->>DB: UPDATE access_token_hash (new SHA-256), INSERT audit ORDER_TOKEN_RECOVERED
        S->>DB: COMMIT
        S-->>B: 200 { accessToken } (plain token, once)
    end
```

## Components and Interfaces

### 1. Shared helpers (`common`)

```java
public final class PhoneNormalizer {
    private static final Pattern NIGERIAN_PHONE = Pattern.compile("^(\\+234|234|0)[789][01]\\d{8}$");
    /** Removes spaces and dashes, then checks the Nigerian pattern. Returns null when invalid. Same behaviour as before. */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replaceAll("[\\s-]", "");
        return NIGERIAN_PHONE.matcher(cleaned).matches() ? cleaned : null;
    }
}

public final class EmailNormalizer {
    private static final Pattern SHAPE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    /** Trim, lowercase (Locale.ROOT), then check shape and length 1..254. Returns null when invalid. Idempotent. */
    public static String normalize(String raw) { ... }
}

public final class StrictJson {
    public static boolean absent(JsonNode n)               // null, JSON null or missing
    public static Optional<String> text(JsonNode n)        // only for textual nodes; numbers are NOT coerced
    public static OptionalLong integer(JsonNode n)         // isIntegralNumber() && canConvertToLong()
    public static Optional<Boolean> bool(JsonNode n)       // isBoolean()
}
```

`OrderService` changes by one line: `static String normalizePhone(String raw) { return PhoneNormalizer.normalize(raw); }`. `TokenServiceTest` still calls `OrderService.normalizePhone` and gets the same results.

`StrictJson` exists because the default Jackson mapper turns the JSON number `123` into the string `"123"` for a `String` field, and `1.0` into `1` for a `long` field. Reading the field as a `JsonNode` and checking the node type is local to the new endpoints and changes nothing else. A JSON `1e3` or `100.0` parses as a floating-point node, so `isIntegralNumber()` is false. A number above `Long.MAX_VALUE` is an integral node but `canConvertToLong()` is false, so it is rejected too. Jackson's default number length limit (1,000 characters) already stops absurd tokens.

### 2. JWT issuing and password hashing (`auth`)

```java
@Component
public class JwtIssuer {
    public enum Role { SELLER, ADMIN }

    public JwtIssuer(@Value("${kiosq.security.jwt-secret:}") String secret,
                     @Value("${kiosq.security.jwt-seller-ttl}") String sellerTtl,
                     @Value("${kiosq.security.jwt-admin-ttl}") String adminTtl,
                     Clock clock) { ... }          // same length checks as JwtAuthFilter; TTLs parsed here

    /** Claims: sub = id, role = SELLER|ADMIN, iat = now, exp = now + ttl(role). Signed HS256/384/512 by key size. */
    public String issue(UUID subject, Role role) { ... }

    /** Package-visible for tests. Throws IllegalStateException naming JWT_SELLER_TTL / JWT_ADMIN_TTL. */
    static Duration parseTtl(String envName, String value) { ... }   // Duration.parse, must be positive
}

@Configuration
public class PasswordConfig {
    @Bean public PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(10); }
}
```

`JwtIssuer` builds its key with `Keys.hmacShaKeyFor(secret.getBytes(UTF_8))`, exactly as `JwtAuthFilter` does, so the filter verifies what the issuer signs. jjwt picks HS256, HS384 or HS512 from the key length, and `verifyWith(key)` accepts any of them. Defaults in `application.properties` are `PT24H` and `PT8H`. A value that is blank, not ISO-8601, zero or negative fails startup with `JWT_SELLER_TTL must be a positive ISO-8601 duration` (the value is not echoed).

`PasswordRules` is a pure class: `static boolean validForRegistration(String p)` is true when the string has at least 8 characters and its UTF-8 encoding is at most 72 bytes. The password is never trimmed or changed (1.5).

### 3. Register and login (`AuthService`, `SellerAccountService`)

```java
@Service
public class AuthService {
    public AuthService(SellerAccountService accounts, SellerRepository sellers, AdminRepository admins,
                       PasswordEncoder encoder, JwtIssuer jwt) {
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());   // same strength as real hashes
    }

    /** Not transactional: the transaction lives inside SellerAccountService.create. */
    public SellerAuthResponse register(JsonNode body);              // 201
    public SellerAuthResponse loginSeller(JsonNode body);           // 200
    public AdminAuthResponse  loginAdmin(JsonNode body);            // 200
}

@Service
public class SellerAccountService {
    private final TransactionTemplate tx;
    /** BEGIN; INSERT; saveAndFlush; COMMIT. Maps unique violations to CONFLICT naming email or whatsappPhone. */
    public Seller create(String fullName, String storeName, String email, String phone, String passwordHash);
    public Seller updateProfile(UUID sellerId, ProfileUpdate update);   // same mapping for whatsappPhone

    /** Pure and unit-testable: constraint name to field. */
    static ApiException toConflict(DataIntegrityViolationException e) { ... }
}
```

**Register** (`POST /api/v1/auth/register`, body read as `JsonNode`):

1. Body must be a JSON object, else `VALIDATION_ERROR` (a missing body or invalid JSON is turned into the same error by the existing handler for `HttpMessageNotReadableException`; an unsupported content type by `HttpMediaTypeNotSupportedException`).
2. Validate in this order and stop at the first failure, naming the field: `fullName` (text, stripped, 1 to 100 characters), `storeName` (same), `email` (`EmailNormalizer`), `whatsappPhone` (text of at most 30 characters, then `PhoneNormalizer`), `password` (`PasswordRules`). Lengths are counted in code points, which matches PostgreSQL `char_length`.
3. Fields `id`, `role`, `createdAt` and bank fields are never read (1.11).
4. Quick conflict check with `sellers.findByEmailLower` and `findByWhatsappPhone` for a friendly path.
5. `encoder.encode(password)`, then `accounts.create(...)`.
6. `jwt.issue(seller.getId(), SELLER)`. Return 201 with `SellerAuthResponse(token, SellerProfile)`.

**Concurrent duplicates (1.9, 4.5).** Step 4 cannot stop two simultaneous requests. The unique indexes do. `SellerAccountService.create` runs `saveAndFlush` inside `TransactionTemplate.execute`. The flush sends the `INSERT` immediately, so the violation is thrown inside the template, the template rolls back, and `DataIntegrityViolationException` leaves the method. `create` catches it **outside** the template and calls `toConflict`:

| Constraint name (from `ConstraintViolationException.getConstraintName()` or `PSQLException.getServerErrorMessage().getConstraint()`) | Field named in the `CONFLICT` message |
|---|---|
| `sellers_email_key` (V1, exact match), `uq_sellers_email_lower` (V2) | `email` |
| `uq_sellers_whatsapp_phone` | `whatsappPhone` |
| anything else | rethrown as is, which becomes `INTERNAL_ERROR` (never a silent 409) |

Exactly one request commits; the others get 409. No response is a 500.

**Login seller** (`POST /api/v1/auth/login`, `{identifier, password}`):

1. **Validate (400s consume nothing).** Both must be text. Missing, null, not a string, or empty after trimming gives `VALIDATION_ERROR` with no throttle call, no lookup and no BCrypt. Either one longer than 254 characters gives `VALIDATION_ERROR` the same way (2.5, 2.12, 2.13).
2. **Build the key.** `LoginIdentifierKey.seller(identifier)`: when `identifier` contains `@`, the trimmed, lowercased value; otherwise `PhoneNormalizer.normalize`. A value that is not a valid phone is an unknown account, not a validation error, so the response does not tell the caller which spelling is wrong. Its key is the fixed string `invalid-identifier`, so garbage identifiers share one entry (memory stays bounded and no real merchant is affected, because no real account has an invalid phone).
3. **Reserve before BCrypt.** `reservation = throttle.reserve(SELLER, key)`. When it is not allowed, throw `RateLimitedException(retryAfterSeconds)` immediately: no account lookup, no hash read, no BCrypt, so a correct password gets the same 429 as a wrong one (2.14, 16.19, 16.20).
4. **Look up.** With `@`: `sellers.findByEmailLower`. Otherwise `findByWhatsappPhone`.
5. **Compare once.** `hash = found ? seller.getPasswordHash() : dummyHash`. `encoder.matches(password, hash)` runs exactly once. A password longer than 72 bytes is not passed to BCrypt (its tail would be ignored); it counts as a mismatch, and the dummy comparison still runs.
6. **Outcome.**
   - Success: `throttle.clear(reservation)` removes every recorded attempt of the key (16.22), then `jwt.issue(id, SELLER)` and `SellerAuthResponse`.
   - Mismatch or unknown account: the reserved allowance stays consumed (16.21, 16.23) and the service throws `ApiException(UNAUTHORIZED, "The login details are not correct.")`, the same status, code and message in both cases (2.3).
   - Any other exception between reserve and outcome (database outage, for example): `throttle.refund(reservation)` gives the allowance back, so an outage cannot lock accounts, and the exception propagates (a 500 is not a 401).

```java
public SellerAuthResponse loginSeller(JsonNode body) {
    Credentials c = Credentials.parse(body, "identifier");              // 400s, nothing reserved
    LoginThrottle.Reservation r = throttle.reserve(Realm.SELLER, LoginIdentifierKey.seller(c.identifier()));
    if (!r.allowed()) throw new RateLimitedException(r.retryAfterSeconds());
    boolean finished = false;
    try {
        Optional<Seller> found = lookup(c.identifier());
        boolean ok = encoder.matches(c.password(), found.map(Seller::getPasswordHash).orElse(dummyHash)) && found.isPresent();
        finished = true;                                                 // 401 or success: no refund
        if (!ok) throw new ApiException(ErrorCode.UNAUTHORIZED, LOGIN_FAILED);
        throttle.clear(r);
        return SellerAuthResponse.of(jwt.issue(found.get().getId(), SELLER), SellerProfile.from(found.get()));
    } finally {
        if (!finished) throttle.refund(r);
    }
}
```

**Login admin** (`POST /api/v1/auth/admin/login`, `{email, password}`) is the same flow against `admins` only, with `AdminRepository.findByEmailLower` and `LoginIdentifierKey.admin(email)` (trimmed, lowercased email) in the `ADMIN` realm. The key spaces are separate, so a seller key can never throttle an admin and the reverse. A seller credential never matches because the lookup never touches `sellers` (2.6).

Both lookups run as their own short read transactions (the repository call). The BCrypt comparison runs after the transaction has ended.

#### `LoginThrottle` (`common.ratelimit`)

```java
public final class LoginThrottle {
    public enum Realm { SELLER, ADMIN }
    public record Reservation(boolean allowed, long retryAfterSeconds, String hashedKey) {}

    public LoginThrottle(int maxFailures, Duration window, int maxEntries, Duration idleEviction, LongSupplier nanoClock)
    public Reservation reserve(Realm realm, String identifierKey);   // atomic; allowed, denied(retryAfter) or store full
    public void clear(Reservation r);                                // successful login: drop every attempt of the key
    public void refund(Reservation r);                               // non-401 failure: give back this one attempt
}

public final class LoginIdentifierKey {                              // pure
    public static String seller(String identifier);
    public static String admin(String email);
}

public class RateLimitedException extends ApiException {
    public RateLimitedException(long retryAfterSeconds) { super(ErrorCode.RATE_LIMITED); ... }
    public long getRetryAfterSeconds();
}
```

- **Counting model.** Each entry holds a short list of reservation timestamps (nanoseconds) for one key, at most `maxFailures` long. `reserve` runs `synchronized` on the entry: drop timestamps older than `window`, and if fewer than `maxFailures` remain, append `now` and admit. Otherwise deny with `retryAfter = max(1, ceil((oldest + window - now) / 1e9))` seconds, which is the time until the oldest attempt leaves the window (16.19). Because the attempt is recorded **before** the BCrypt comparison, N concurrent requests for one key can start at most `maxFailures` comparisons per window (16.24). A success clears the list, so a request that was admitted but fails later is still counted until a success clears it. A reservation counts as a failure until the outcome says otherwise, which is what makes the reserve-first order safe.
- **Defaults and configuration.** `kiosq.ratelimit.login-failures.max=10` and `kiosq.ratelimit.login-failures.window=15m` (16.18). `RateLimitProperties` validates both are positive and fails startup naming the property.
- **Key storage.** The map key is `SHA-256(realm + ":" + identifierKey)` as hex, so an identifier never sits in memory in clear text and is never logged (16.25).
- **Memory bounds (16.26).** The entry type implements the same `Expirable` contract as `TokenBucket`, and both use one generic `BoundedStore<V extends Expirable>` (the cap, retire-then-remove eviction and `STORE_FULL` logic described for `BucketStore`, now shared). An entry is evictable when its list is empty or all its timestamps are older than the window, or when it has been idle for `idle-eviction` (1 hour). The cap is 10,000 entries. At the cap the oldest evictable entries go first. When nothing can be evicted, `reserve` returns a denial and `AuthService` throws `RateLimitedException(60)`: the login is rejected, never allowed unlimited.
- **Clock.** The same injectable `LongSupplier` as the buckets, so jqwik tests drive a fake clock.
- **Logging.** The throttle logs nothing about identifiers, their hashes or passwords. `AuthService` does not log the 429 either (the filter-level WARN throttle in section 11 does not apply to this path).
- **Cost to an attacker and to merchants.** Failed logins for known and unknown accounts are counted the same, so the 429 does not reveal whether an account exists (16.23). Anyone who knows an identifier can lock it out for up to 15 minutes (Assumption 19, Risks). The per-IP `auth` limit of 60 per minute runs earlier in the filter and is independent.

### 4. Initial admin seeder (`auth`)

```java
public final class InitialAdminSeedPlan {                       // pure
    public enum Action { SEED, SKIP_UNSET, WARN_PARTIAL, WARN_INVALID }
    public record Decision(Action action, List<String> variableNames) {}
    public static Decision decide(String rawEmail, String rawPassword) { ... }
}

@Component
public class InitialAdminSeeder implements ApplicationRunner {
    public InitialAdminSeeder(@Value("${kiosq.admin.initial-email:}") String email,
                              @Value("${kiosq.admin.initial-password:}") String password,
                              JdbcTemplate jdbc, TransactionTemplate tx, PasswordEncoder encoder) { ... }
    @Override public void run(ApplicationArguments args) { ... }
}
```

**Choice: advisory lock plus emptiness check in one transaction, with `ON CONFLICT (email) DO NOTHING` as a second guard.**

```java
tx.execute(s -> {
    jdbc.queryForList("SELECT pg_advisory_xact_lock(?)", SEED_LOCK_KEY);        // released at commit or rollback
    Integer admins = jdbc.queryForObject("SELECT count(*) FROM admins", Integer.class);
    if (admins != null && admins > 0) return Result.SKIPPED;
    jdbc.update("INSERT INTO admins (id, email, password_hash) VALUES (?, ?, ?) ON CONFLICT (email) DO NOTHING",
                UUID.randomUUID(), email, encoder.encode(password));
    return Result.SEEDED;
});
```

Why this and not `ON CONFLICT` alone: the unique email only stops two instances that use the **same** email. If two instances start together with different `INITIAL_ADMIN_EMAIL` values (a rolling deploy with a changed variable), both would see an empty table and both would insert. The advisory lock makes the second instance wait until the first commits, and then its count is 1, so it skips. The lock is transaction-scoped, so a crashed instance cannot leave it held. It is PostgreSQL-specific, which is fine because the project is PostgreSQL-only. The BCrypt hash is computed after the emptiness check, so a normal restart with existing admins does no hashing.

Behaviour per Requirement 3, decided by `InitialAdminSeedPlan.decide` before any database call:

| Inputs | Action | Log |
|---|---|---|
| both blank or unset | `SKIP_UNSET` | one INFO: no initial admin seeded |
| exactly one non-blank | `WARN_PARTIAL` | one WARN naming the missing variable |
| email not valid or over 254 characters, or password under 8 characters or over 72 UTF-8 bytes | `WARN_INVALID` | one WARN naming each invalid variable |
| both valid | `SEED` | after the transaction: one INFO "initial admin was seeded" only if a row was inserted |

The email is trimmed and lowercased. The password is never logged, neither plain nor hashed, and the WARN lines contain variable names only. `run` catches `DataAccessException` from the transaction, logs one WARN with no values, and lets startup continue (3.3). When `admins` already has rows, nothing is logged at WARN (3.2). An `ApplicationRunner` runs after the context is fully built and Flyway has migrated, and before the app reports ready, so the first login works as soon as the service is up.

### 5. Product validation (`product`)

```java
public record ValidatedProduct(String name, String description, String imageUrl,
                               long askingPriceKobo, long floorPriceKobo, Boolean active) {}   // active null = not supplied

public final class ProductInputValidator {                     // pure
    public ProductInputValidator(long maxOrderKobo, CloudinaryImageUrlValidator urls) { ... }

    /** pathPrefix is "" for a single product and "products[3]." for a batch item.
     *  Returns the validated values or throws ApiException(VALIDATION_ERROR, "<pathPrefix><field> <reason>"). */
    public ValidatedProduct validate(JsonNode item, String pathPrefix, boolean allowActive);
}
```

Field order (the first failure wins): `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, then `active` (only when `allowActive`, which is true on update and false on create, where it is ignored).

| Field | Rule |
|---|---|
| `name` | text node (a number is rejected), stripped, 1 to 150 code points. The stripped value is stored. |
| `description` | optional. Absent or null becomes `""`. Otherwise text of at most 2,000 code points. |
| `imageUrl` | required text, at most 2,048 characters, and `CloudinaryImageUrlValidator.isValid`. |
| `askingPriceKobo` | required integral number, `> 0` and `<= FeeProperties.getMaxOrderKobo()`. The message says "must be a whole number of kobo between 1 and N" so the add-product form can show the cap. |
| `floorPriceKobo` | optional. Absent or null becomes the asking price. Otherwise an integral number with `0 < floor <= asking`. |
| `active` | optional on update. A boolean node, else `VALIDATION_ERROR`. |
| `id`, `sellerId`, `createdAt` | never read. |

Whitespace is stripped with `String.strip()` (Unicode whitespace), and lengths are counted with `codePointCount`, because the database counts characters, not UTF-16 units.

**`CloudinaryImageUrlValidator`** (pure, built from the cloud name):

```java
public final class CloudinaryImageUrlValidator {
    public CloudinaryImageUrlValidator(String cloudName) { ... }
    public boolean isValid(String url) {
        if (url == null || url.isEmpty() || url.length() > 2048) return false;
        URI uri;
        try { uri = new URI(url); } catch (URISyntaxException e) { return false; }   // spaces, bad escapes, etc.
        if (uri.isOpaque() || uri.getScheme() == null || !uri.getScheme().equalsIgnoreCase("https")) return false;
        if (uri.getRawFragment() != null) return false;
        String authority = uri.getRawAuthority();           // includes any userinfo and port
        if (authority == null || !authority.equalsIgnoreCase("res.cloudinary.com")) return false;
        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.indexOf('\\') >= 0 || uri.getPath().indexOf('\\') >= 0) return false;
        String[] seg = rawPath.substring(1).split("/", -1);        // rawPath starts with "/"
        if (seg.length < 4) return false;
        if (!seg[0].equals(cloudName) || !seg[1].equals("image") || !seg[2].equals("upload")) return false;
        for (int i = 3; i < seg.length; i++) {
            if (seg[i].isEmpty()) return false;
            if (percentDecode(seg[i]).equals("..")) return false;      // catches "..", "%2e%2e", ".%2E", "%2E."
        }
        return true;
    }
}
```

Decisions:
- **Authority comparison.** Comparing the whole raw authority to `res.cloudinary.com` rejects userinfo (`a@res.cloudinary.com`), an explicit port (`:443`), a look-alike host (`res.cloudinary.com.evil.com`), and a trailing-dot host in one test.
- **Query string: allowed.** The glossary lists fragment but not query. Rejecting queries would need a requirement change, so it is not done. A query cannot change which host or cloud the browser loads from, and the frontend uses the URL only as an `<img src>`. The 2,048 length cap still applies.
- **Dot segments.** Each raw segment is percent-decoded once and compared to `..`. Double encoding (`%252e%252e`) decodes to the literal text `%2e%2e`, which is not a dot segment for Cloudinary or for a browser, so it is not rejected. A backslash is rejected both raw and after decoding (`%5C`).
- **Empty segments** after `/image/upload/` (for example `upload//x` or a trailing slash) are rejected. Cloudinary never emits them. This refines the glossary ("at least one more non-empty path segment") and does not contradict it.
- **Case.** Scheme and host are compared case-insensitively. The cloud name and the words `image` and `upload` are compared case-sensitively.

**`CloudinaryProperties`** (`@ConfigurationProperties("kiosq.cloudinary")`) holds `cloudName`. A `@PostConstruct` check, active in **every** profile, fails startup with `CLOUDINARY_CLOUD_NAME is missing or invalid` when the value is blank or does not match `^[A-Za-z0-9_-]+$`. This also guarantees the cloud name can never contain a `/` that would change the path check. The `ProductInputValidator` and the validators are built as beans from this value.

### 6. Seller product endpoints (`product`)

```java
@RestController @RequestMapping("/api/v1/seller/products")
public class SellerProductController {
    @PostMapping                @ResponseStatus(CREATED)  SellerProductView create(@AuthenticationPrincipal SellerPrincipal s, @RequestBody JsonNode body);
    @PostMapping("/batch")      @ResponseStatus(CREATED)  List<SellerProductView> batch(@AuthenticationPrincipal SellerPrincipal s, @RequestBody JsonNode body);
    @PutMapping("/{id}")        SellerProductView update(@AuthenticationPrincipal SellerPrincipal s, @PathVariable String id, @RequestBody JsonNode body);
    @GetMapping                 List<SellerProductView> list(@AuthenticationPrincipal SellerPrincipal s);
}

@Service
public class SellerProductService {
    static final int PRODUCT_CAP = 20;

    @Transactional
    public List<SellerProductView> createAll(UUID sellerId, List<ValidatedProduct> items) {
        sellers.findByIdForUpdate(sellerId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        long existing = products.countBySellerId(sellerId);
        if (existing + items.size() > PRODUCT_CAP) throw new ApiException(ErrorCode.PRODUCT_LIMIT_EXCEEDED, ...);
        Instant base = clock.instant();
        List<Product> rows = IntStream.range(0, items.size())
            .mapToObj(i -> new Product(UUID.randomUUID(), sellerId, ..., base.plus(i, ChronoUnit.MICROS))).toList();
        return products.saveAll(rows).stream().map(SellerProductView::from).toList();   // one transaction: all or nothing
    }

    @Transactional
    public SellerProductView update(UUID sellerId, String rawId, ValidatedProduct v) { ... }   // findByIdAndSellerId, NOT_FOUND

    @Transactional(readOnly = true)
    public List<SellerProductView> list(UUID sellerId) { ... }   // findBySellerIdOrderByCreatedAtDescIdDesc
}
```

How the pieces fit:

- **Where the seller id comes from.** Only the `SellerPrincipal` (JWT `sub`). Nothing in the body, path or query is used as a seller id (5.8, 6.8).
- **Single create.** The body must be an object. `validate(body, "", false)`, then `createAll(sellerId, List.of(v))`.
- **Batch.** The body must be an object with `products` as a JSON array of 1 to 20 elements (missing, null, not an array, empty or longer than 20 gives `VALIDATION_ERROR`, 7.4). Each element must be an object, otherwise the message is `products[i] must be an object`. Items are validated in order with prefix `products[i].`, so the first failure yields messages such as `products[3].askingPriceKobo must be a whole number of kobo between 1 and 5000000` (7.5). Validation finishes for all items before any database call. Validation errors (400) therefore win over the cap error (422) when both apply.
- **Cap and concurrency (7.6, 7.7).** `findByIdForUpdate` is `SELECT ... FOR UPDATE` on the seller row (`@Lock(PESSIMISTIC_WRITE)`). Two concurrent creates for one seller queue on that lock, so the count query inside the lock always sees the other request's committed rows. A request that brings the total to exactly 20 passes. The cap counts active and inactive products (`countBySellerId`).
- **Atomicity (7.2, 7.8).** `saveAll` runs in the one `@Transactional` method. Any failure rolls back every row and the global handler returns `INTERNAL_ERROR`.
- **Order of results.** `created_at` of item `i` is `base + i microseconds`, so the batch keeps request order in the database and sorts deterministically (`created_at DESC, id DESC`) in the list.
- **Update (8.1 to 8.4).** `PUT` replaces the editable fields. The id is parsed manually. A malformed id, an unknown id and another seller's id all give the same `NOT_FOUND` response (`findByIdAndSellerId`). `active` omitted leaves the stored value (8.2). An omitted `floorPriceKobo` resets the floor to the asking price, because PUT replaces. Existing orders keep their snapshot prices because `orders` stores its own copies (8.7).
- **List.** `findBySellerIdOrderByCreatedAtDescIdDesc`, using `idx_products_seller_created`. An empty list returns `[]`.
- **No delete endpoint** (7.9). A product is hidden with `active:false`. The public endpoint already filters on `active` (8.8).

`Product` gets one extra constructor that takes `createdAt`. The existing constructor stays.

### 7. Seller profile (`seller`)

```java
@RestController @RequestMapping("/api/v1/seller/profile")
public class SellerProfileController {
    @GetMapping SellerProfile get(@AuthenticationPrincipal SellerPrincipal s);
    @PutMapping SellerProfile put(@AuthenticationPrincipal SellerPrincipal s, @RequestBody JsonNode body);
}

public record ProfileUpdate(String fullName, String storeName, String whatsappPhone, BankDetails bank) {}   // bank null = clear
public record BankDetails(String bankName, String accountNumber, String accountName) {}
```

`PUT` validation order: `fullName`, `storeName`, `whatsappPhone` (same rules as registration), then bank details. A bank field counts as **present** when its JSON value is not null. The three must be all present or all absent (`bankName` 1 to 100 characters, `accountNumber` exactly 10 ASCII digits, `accountName` 1 to 100 characters, after trimming). An empty string is present, so it fails the length rule and names the field. All absent clears the stored details (5.5). `email`, `password`, `id` and `createdAt` in the body are ignored (5.7). A phone that belongs to another seller gives `CONFLICT` naming `whatsappPhone`, through the same `SellerAccountService` mapping. Validation runs before any write, so a rejected request leaves the seller unchanged, including bank details (5.12).

`SellerProfile` is `record SellerProfile(UUID id, String email, String fullName, String storeName, String whatsappPhone, String bankName, String accountNumber, String accountName, Instant createdAt)`. It has **no** `@JsonInclude(NON_NULL)`: Requirement 5.1 says unset bank fields are returned as `null`. The password hash has no component. The TypeScript type marks those fields as `string | null`.

### 8. Seller order list and detail (`order`)

```java
public record SellerOrderSummary(UUID orderId, UUID productId, String productName, OrderState state, long totalKobo,
                                 String buyerName, Instant createdAt, Instant paidAt, Instant dispatchedAt, Instant deliveredAt) {}

public record SellerOrderDetail(/* all summary fields */, String buyerPhone, String deliveryAddress, DeliveryMethod deliveryMethod,
                                Instant inspectionDeadline, String productImageUrl, long payoutKobo, boolean pinLocked) {}
// both annotated @JsonInclude(NON_NULL): null timestamps, deliveryMethod and productImageUrl are omitted

@Repository
public class SellerOrderQueryRepository {
    public SellerOrderQueryRepository(JdbcTemplate jdbc) { ... }
    public List<SellerOrderSummary> findVisible(UUID sellerId, int limit);
    public Optional<SellerOrderDetail> findVisibleOne(UUID sellerId, UUID orderId);
}
```

Exact SQL (the state list is one constant, `VISIBLE_STATES`, and a unit test checks that it equals the `OrderState` values minus `CREATED`, `EXPIRED`, `CANCELLED`):

```sql
-- list
SELECT o.id, o.product_id, p.name, o.state, o.total_kobo, o.buyer_name,
       o.created_at, o.paid_at, o.dispatched_at, o.delivered_at
FROM orders o JOIN products p ON p.id = o.product_id
WHERE o.seller_id = ?
  AND o.state IN ('PAID','DISPATCHED','DELIVERED','RELEASABLE','PAID_OUT','DISPUTED','REFUNDED')
ORDER BY o.created_at DESC, o.id DESC
LIMIT 100

-- detail
SELECT o.id, o.product_id, p.name, o.state, o.total_kobo, o.buyer_name,
       o.created_at, o.paid_at, o.dispatched_at, o.delivered_at,
       o.buyer_phone, o.delivery_address, o.delivery_method, o.inspection_deadline,
       p.image_url, (o.item_price_kobo - o.seller_fee_kobo) AS payout_kobo, o.pin_locked
FROM orders o JOIN products p ON p.id = o.product_id
WHERE o.id = ? AND o.seller_id = ?
  AND o.state IN ('PAID','DISPATCHED','DELIVERED','RELEASABLE','PAID_OUT','DISPUTED','REFUNDED')
```

- Every query filters on `seller_id` taken from the principal. The id in the path is only an extra condition. A malformed id, a missing order, another seller's order and an unpaid order all return the same `NOT_FOUND` (the `SellerOrderQueryService` parses the id itself and throws the same `ApiException` in every case, 10.3, 10.4).
- `payoutKobo` is `item_price_kobo - seller_fee_kobo` from the stored columns, as `long` (10.7). `pinLocked` is the stored flag. The attempt count is not selected (10.8).
- The queries never select `pin_*`, `access_token_hash`, `payment_reference`, `checkout_link`, `buyer_fee_kobo`, `seller_fee_kobo` or the floor price. The records have no component for them, so a later edit cannot add them by accident.
- The list uses `idx_orders_seller_created` for the seller and the newest-first order, and filters the state. The `LIMIT 100` is the 100-order cap (9.1).
- The controller is a new `SellerOrderQueryController` on `/api/v1/seller/orders` with two `GET` methods. The existing `SellerOrderController` (dispatch, deliver) is not modified.

### 9. Dashboard (`seller`)

```java
public record DashboardSummary(long availablePayoutKobo, long lockedInEscrowKobo, long awaitingPinCount, long dealsCompletedCount) {}

@Repository
public class DashboardQueryRepository {
    public DashboardSummary summarize(UUID sellerId) { ... }       // one query
}
```

```sql
SELECT
  CAST(COALESCE(SUM(item_price_kobo - seller_fee_kobo)
        FILTER (WHERE state IN ('PAID','DISPATCHED','DELIVERED','DISPUTED')), 0) AS BIGINT) AS locked_in_escrow_kobo,
  CAST(COALESCE(SUM(item_price_kobo - seller_fee_kobo)
        FILTER (WHERE state = 'RELEASABLE'), 0) AS BIGINT)                                  AS available_payout_kobo,
  COUNT(*) FILTER (WHERE state = 'DISPATCHED')                                              AS awaiting_pin_count,
  COUNT(*) FILTER (WHERE state = 'PAID_OUT')                                                AS deals_completed_count
FROM orders
WHERE seller_id = ?
  AND state IN ('PAID','DISPATCHED','DELIVERED','DISPUTED','RELEASABLE','PAID_OUT')
```

- One round trip over all of the seller's orders, not limited to 100 and not summed in Java (15.7). An aggregate query with no `GROUP BY` always returns exactly one row, so with no matching orders `COALESCE` gives 0 and `COUNT` gives 0 (15.8). `SUM` of `BIGINT` is `NUMERIC` in PostgreSQL, so the sum itself cannot overflow. The `CAST` back to `BIGINT` can only fail above 9.2e18 kobo, which would need about 1.8 trillion orders of the maximum size (15.9).
- `REFUNDED`, `CREATED`, `EXPIRED` and `CANCELLED` are excluded by the `WHERE state IN (...)`, and `DISPUTED` is counted in `lockedInEscrowKobo` as the requirement says (15.2 to 15.6).
- **Index use (15.13).** `idx_orders_seller_state (seller_id, state)` lets PostgreSQL find the seller's rows with an equality on `seller_id` and a range of the listed states, so it reads only that seller's rows instead of the whole table. The price columns come from the heap. A covering `INCLUDE` index is not added (YAGNI at beta volumes).
- `DashboardService` reads the seller id from the principal only. The response record has exactly four `long` fields and no buyer data, tokens, PINs or references (15.11). The meaning of `availablePayoutKobo` ("released and waiting for the admin transfer, not withdrawable") is the frontend's wording, not the API's.

### 10. Public product and buyer order view enrichment

**Public product (`ProductService.getPublic`).** One joined query replaces the lookup:

```java
// ProductRepository
@Query("select new com.kiosq.product.dto.PublicProductView(p.id, p.name, p.description, p.imageUrl, p.askingPriceKobo, s.storeName) "
     + "from Product p join Seller s on s.id = p.sellerId where p.id = :id and p.active = true")
Optional<PublicProductView> findPublicById(@Param("id") UUID id);

public record PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo,
                                @JsonInclude(JsonInclude.Include.NON_NULL) String sellerStoreName) {
    public PublicProductView(UUID id, String name, String description, String imageUrl, long priceKobo) {
        this(id, name, description, imageUrl, priceKobo, null);       // kept for existing callers and tests
    }
}
```

There is no class-level `NON_NULL` on this record. The existing response writes `"description": null` when the description is null, and adding class-level `NON_NULL` would drop that field and change the existing response (11.1). Only the new component is `NON_NULL`. Inactive and unknown products still give `PRODUCT_NOT_FOUND` and carry no seller data (11.3). `OrderService.create` keeps using `findByIdAndActiveTrue`.

**Buyer order view (`OrderViewService`).**

```java
public record ProductStoreInfo(String productName, String productImageUrl, String sellerStoreName) {}

public interface ProductStoreLookup { Optional<ProductStoreInfo> find(UUID productId); }

@Component  // backed by one query: select new ProductStoreInfo(p.name, p.imageUrl, s.storeName) from Product p, Seller s where p.id = :id and s.id = p.sellerId
class JpaProductStoreLookup implements ProductStoreLookup { ... }

// OrderView: three components appended after deliveryPin (class is already NON_NULL)
public record OrderView(..., String deliveryPin, String productName, String productImageUrl, String sellerStoreName) {
    public OrderView(/* the old 16 components */) { this(..., null, null, null); }
}

// OrderViewService
@Autowired public OrderViewService(OrderRepository o, TokenService t, PaymentConfirmationService c, PinService p, ProductStoreLookup lookup) { ... }
public OrderViewService(OrderRepository o, TokenService t, PaymentConfirmationService c, PinService p) { this(o, t, c, p, id -> Optional.empty()); }
```

- The extra lookup runs once per order view, only after the token check passes, so a request with a bad token still gets `FORBIDDEN` with none of the new fields (12.3). It is one indexed primary-key join, not a per-row query, so there is no N+1.
- It returns the **current** stored values (12.6). If the product or seller row were missing, `Optional.empty()` leaves the three fields null and `NON_NULL` omits them (12.2).
- The PIN rule (`deliveryPin` only in PAID or DISPATCHED with a valid token) is not touched (12.5). No other seller or product field is added (12.4).
- Existing tests that build `OrderView` or `PublicProductView` directly use the kept constructors, and the three call sites that construct `OrderViewService` with four arguments still compile.

### 11. Rate limiting (`common.ratelimit`)

#### Rules

| Rule id | Method and path pattern | Key scopes | Default limit |
|---|---|---|---|
| `auth` | any method, `/api/v1/auth/**` | `CLIENT_IP` | 60 per 1 minute |
| `recover` | `POST /api/v1/orders/*/recover-token` | `CLIENT_IP`, then `ORDER_ID` | 20 per 1 hour per IP, 5 per 1 hour per order |
| `deliver` | `POST /api/v1/seller/orders/*/deliver` | `CLIENT_IP` | 60 per 1 minute |
| `webhook` | `POST /api/v1/webhooks/flutterwave` | `CLIENT_IP` | 600 per 1 minute |

Nothing else is limited, including order creation and product endpoints, except by the `LoginThrottle` (section 3), which is the only other limit (16.11). The filter limits per IP only; the throttle limits per login identifier and cannot live in the filter because the identifier is in the body. `OPTIONS` preflights never reach the limiter because `CorsFilter` answers them first.

A `Limit(int capacity, Duration period)` refills continuously at `capacity / period`. The bucket starts full, so a limit of "5 per hour" allows 5 immediate attempts and then one more every 12 minutes.

#### Configuration

```properties
# application.properties (plain defaults; override with relaxed-binding env names such as KIOSQ_RATELIMIT_AUTH_CAPACITY)
kiosq.ratelimit.auth.capacity=60
kiosq.ratelimit.auth.period=1m
kiosq.ratelimit.recover-ip.capacity=20
kiosq.ratelimit.recover-ip.period=1h
kiosq.ratelimit.recover-order.capacity=5
kiosq.ratelimit.recover-order.period=1h
kiosq.ratelimit.deliver.capacity=60
kiosq.ratelimit.deliver.period=1m
kiosq.ratelimit.webhook.capacity=600
kiosq.ratelimit.webhook.period=1m
kiosq.ratelimit.login-failures.max=10
kiosq.ratelimit.login-failures.window=15m
kiosq.ratelimit.max-buckets=10000
kiosq.ratelimit.idle-eviction=1h
```

These keys have no `${VAR}` placeholder, so `EnvExampleTest` does not require them in `.env.example`. Spring's relaxed binding lets Render or a developer override any of them with an environment variable such as `KIOSQ_RATELIMIT_AUTH_CAPACITY=20`. A comment in `.env.example` documents this (comments are ignored by the test). `RateLimitProperties` is `@Validated` and fails startup naming the property (`kiosq.ratelimit.auth.capacity must be positive`) when a capacity or period is not positive, when `capacity * period` in nanoseconds would overflow a `long`, when `login-failures.max` or `login-failures.window` is not positive, or when `idle-eviction` is shorter than the longest period or than `login-failures.window` (otherwise eviction would hand out free refills or forget failures early).

#### `TokenBucket` (pure)

```java
public final class TokenBucket {
    public TokenBucket(int capacity, Duration period, long nowNanos)       // starts full
    public synchronized Result tryConsume(long nowNanos)                   // ADMITTED | DENIED(retryAfterNanos) | RETIRED
    public synchronized boolean isFull(long nowNanos)
    public synchronized long lastAccessNanos()
    public synchronized boolean retireIfEvictable(long nowNanos, long idleNanos)   // sets the retired flag
}
```

Integer arithmetic only. Credit is stored in "token-nanoseconds": one token costs `periodNanos` units, and the bucket gains `capacity` units per elapsed nanosecond. A full bucket holds `capacity * periodNanos` units (checked with `multiplyExact` at startup). Refill is lazy: on each call `elapsed = clamp(now - last, 0, periodNanos)`, `available = min(full, available + elapsed * capacity)`. A call admits when `available >= periodNanos`. Otherwise the wait is `ceil((periodNanos - available) / capacity)` nanoseconds. `Retry-After` is `max(1, ceil(wait / 1e9))` seconds. Every method is `synchronized` on the bucket, so N concurrent callers can never take more than the credit that exists. Time comes from a `LongSupplier` (`System::nanoTime`, which is monotonic and not affected by wall-clock changes). Tests pass a fake supplier.

#### `BucketStore` (bounded)

The cap, eviction and `STORE_FULL` logic below lives in a generic `BoundedStore<V extends Expirable>` (`Expirable`: `lastAccessNanos()`, `isEvictable(now)`, `retireIfEvictable(now)`). `BucketStore` is `BoundedStore<TokenBucket>` plus the rule keys, and `LoginThrottle` uses `BoundedStore` for its entries, so both have identical bounds (16.13, 16.14, 16.26).

```java
public final class BucketStore {
    public BucketStore(int maxBuckets, Duration idleEviction, LongSupplier nanoClock)
    public Admission tryConsume(String key, Limit limit)      // ADMITTED | DENIED(retryAfterSeconds) | STORE_FULL
    public int evictExpired()                                  // used by the scheduled cleanup and at the cap
    public int size()
}
```

- Storage is a `ConcurrentHashMap<String, TokenBucket>`. The key is `ruleScope + ":" + subject`.
- Lookup of an existing key takes no store-wide lock. **Creating** a key takes one `synchronized` block on the store: it re-checks the map, and if `size() >= maxBuckets` it runs the eviction below. If space is still not available it returns `STORE_FULL`, which the filter turns into 429 `RATE_LIMITED` (16.14). The cap is therefore strict.
- A bucket is evictable when it has refilled to full (dropping it loses nothing, because a new bucket also starts full) or has been idle for `idle-eviction` (16.13). At the cap, evictable buckets are removed oldest-last-access first, at least `max(1, maxBuckets / 100)` of them.
- Eviction retires the bucket under the bucket's own lock and then removes it from the map. A caller that holds a retired bucket gets `RETIRED` and retries with a fresh lookup. This stops a token from being consumed on an orphaned bucket.
- A `@Scheduled(fixedDelay = 10 min)` method in `RateLimitService` calls `evictExpired()` so idle buckets leave memory even without traffic pressure. `@EnableScheduling` is already declared in `ReleaseScheduler`.

#### `RateLimitService` and `RateLimitFilter`

```java
public class RateLimitService {
    public record Decision(boolean allowed, long retryAfterSeconds, String ruleId) {}
    public Decision check(String method, String path, String clientIp) { ... }       // pure of servlet types: easy to test
}

public class RateLimitFilter extends OncePerRequestFilter {      // not a bean; SecurityConfig adds it
    public RateLimitFilter(RateLimitService service, ObjectMapper mapper) { ... }
    protected void doFilterInternal(req, res, chain) {
        Decision d = service.check(req.getMethod(), req.getRequestURI(), req.getRemoteAddr());
        if (d.allowed()) { chain.doFilter(req, res); return; }
        res.setStatus(429);
        res.setHeader("Retry-After", Long.toString(d.retryAfterSeconds()));
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        mapper.writeValue(res.getWriter(), ErrorResponse.of(ErrorCode.RATE_LIMITED, "Too many tries. Please wait and try again."));
    }
}
```

- Rule matching uses Spring's `PathPatternParser`. A request matches at most one rule.
- The filter never reads the request body, never writes an audit row and never changes order state (16.9). It writes the JSON itself because it runs outside controller advice; `CorsFilter` has already added the CORS headers.
- **Scopes of one rule are all consumed, in order.** For `recover` the IP bucket is consumed first, then the order bucket. If the second denies, the token taken from the first is not returned. A blocked attempt therefore still costs the IP, which is the safer behaviour against guessing. `Retry-After` is the wait of the bucket that denied.
- **Order-id key.** The path segment is parsed with `UUID.fromString` and, when it parses, re-printed in canonical lowercase form. `UUID.fromString` is lenient (`0-0-0-0-1` is a valid UUID), and without canonicalisation a caller could create many buckets for one order. A segment that does not parse is lowercased and truncated to 64 characters and used as is. The bucket is consumed whether or not the order exists, so the limit never reveals whether an order exists (17.5, 16.4). The number of such buckets a caller can make is bounded by the per-IP bucket and by the store cap.
- **Logging (16.16).** At most one WARN per rule per minute, containing the rule id and the first 8 hex characters of a SHA-256 of the IP. No tokens, phones, PINs or bodies.

#### Client IP behind Render

```properties
server.forward-headers-strategy=native
# Tomcat RemoteIpValve defaults: internal proxies are private ranges (10/8, 172.16/12, 192.168/16, 127/8, ::1).
# Left at the default on purpose. remote-ip-header defaults to X-Forwarded-For.
```

With `native`, Tomcat's `RemoteIpValve` handles the header **before** Spring sees the request. If the TCP peer is an internal proxy, the valve reads `X-Forwarded-For` from right to left, skips every hop that is an internal proxy, and takes the first address that is not. `request.getRemoteAddr()` then returns that address. The filter always uses `getRemoteAddr()` and never reads `X-Forwarded-For` itself. A value the client puts at the left of the header is never reached, because the platform proxy appends the real peer address on the right. If the peer is **not** an internal proxy (for example a developer calling the port directly), the header is ignored entirely.

What is assumed about Render and has to be verified after the first deploy (this design could not confirm Render's exact headers):
1. Render's load balancer connects from a private address and appends the connecting client address to `X-Forwarded-For`.
2. If a CDN sits in front of that balancer, the address the balancer sees may be the CDN edge, not the user. Then many users share one bucket (over-limiting), but a caller still cannot choose their own bucket.

Check after deploying: (a) send 11 wrong logins from a phone on mobile data, expect 429 on the 11th; (b) from a laptop on a different network, expect login to still work; (c) from the first network add `X-Forwarded-For: 1.2.3.4` to the request and confirm the 429 does not go away. If (b) fails, the proxy hops are not being recognised as internal and `server.tomcat.remoteip.internal-proxies` must be widened. If (c) fails, the header is being trusted from a client-controlled position and the limiter must be treated as ineffective until fixed. With no trustworthy forwarded address, the socket address is used (Assumption 16).

### 12. Order token recovery (`order`)

```java
public record RecoverTokenResponse(String accessToken) {}

@RestController @RequestMapping("/api/v1/orders")
public class OrderTokenRecoveryController {
    @PostMapping("/{id}/recover-token")
    RecoverTokenResponse recover(@PathVariable("id") String id, @RequestBody JsonNode body) { ... }
}

@Service
public class RecoverTokenService {
    /** The only states in which a token can be recovered. PAID and DISPATCHED are excluded on purpose (see Residual risk). */
    static final Set<OrderState> RECOVERY_ALLOWED_STATES = EnumSet.of(CREATED, DELIVERED, DISPUTED);

    @Transactional
    public RecoverTokenResponse recover(String rawId, String normalisedPhone) {
        UUID id = parseOrNull(rawId);                                         // malformed -> same path as "not found"
        Optional<Order> found = id == null ? Optional.empty() : orders.findByIdForUpdate(id);   // 1. SELECT ... FOR UPDATE
        String stored = found.map(Order::getBuyerPhone).orElse(DUMMY_PHONE);
        boolean phoneOk = MessageDigest.isEqual(stored.getBytes(UTF_8), normalisedPhone.getBytes(UTF_8));   // 2. constant time, always runs
        boolean stateOk = found.isPresent() && RECOVERY_ALLOWED_STATES.contains(found.get().getState());    // 3. state, only after the compare
        if (!(phoneOk & stateOk)) {                                           // non-short-circuit: both flags are already computed
            throw new ApiException(ErrorCode.FORBIDDEN);                      // one message for every failure
        }
        Order order = found.get();
        TokenService.IssuedToken t = tokenService.issue();
        order.replaceAccessTokenHash(t.hash());
        orders.save(order);
        audit.record(order.getId(), "ORDER_TOKEN_RECOVERED", null, null, Actor.buyer(), Map.of("state", order.getState().name()));
        return new RecoverTokenResponse(t.token());
    }
}
```

`Order` gets one method, kept narrow so the entity invariant (a 64-character lowercase hex hash) still holds:

```java
/** Replaces the buyer token hash (token recovery). Does not touch state, ledger or PIN. */
public void replaceAccessTokenHash(String newHash) {
    if (newHash == null || !newHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid token hash");
    this.accessTokenHash = newHash;
}
```

How each requirement is met:
- **Body before lookup (17.3).** The controller checks that the body is an object, `buyerPhone` is text, and `PhoneNormalizer.normalize` returns non-null, before it calls the service. Failure gives `VALIDATION_ERROR` with no order lookup. This runs before the id is looked at, so the 400 does not depend on whether the order exists.
- **Uniform failure (17.5).** The id is a `String` path variable that the service parses itself. A malformed id, an unknown order, a wrong phone, and any state outside `RECOVERY_ALLOWED_STATES` (`PAID`, `DISPATCHED`, `RELEASABLE`, `PAID_OUT`, `REFUNDED`, `EXPIRED`, `CANCELLED`) all end in the same `ApiException(FORBIDDEN)` with the default message and body. Every failure path performs the same work: the row lock (when the id parses), the phone compare (against a fixed dummy phone when no order was found) and the state check, then one throw. No failure path writes to the database, writes an audit row, rotates the hash or returns a token.
- **Constant-time compare, then state (17.6).** `MessageDigest.isEqual` on the UTF-8 bytes of the two normalised phones, evaluated for every request that passes validation, before the state is looked at, and the two results are combined without short-circuiting. Neither the response nor its timing shows whether the phone matched. The phones are compared as written, so `0803...` and `+234803...` do not match each other (Assumption 3).
- **Allowed states (17.11).** Only `CREATED`, `DELIVERED` and `DISPUTED` can succeed. In those three states the buyer order view never shows the delivery PIN (it shows it only in `PAID` and `DISPATCHED`), so a recovered token exposes nothing sensitive.
- **Row lock (17.4, 17.10).** `findByIdForUpdate` is `SELECT ... FOR UPDATE`. Two concurrent recoveries run one after the other and the last committed hash is the valid one.
- **Rotation (17.7).** `TokenService.issue()` (32 random bytes, base64url) and a new SHA-256 hash stored in the same transaction. The old token stops working immediately because `OrderViewService` compares against the stored hash.
- **Audit (17.8).** One `ORDER_TOKEN_RECOVERED` row, actor `BUYER`, with `details = {"state": "<STATE>"}`. `AuditService.isSensitiveKey("state")` is false, and the details hold no token, phone or PIN. The row commits with the hash change or not at all.
- **No other change (17.12).** No state transition, ledger entry or PIN column is touched. The PIN is not in the response or the audit row (17.9).
- **Rate limits (17.13).** Applied by the filter before the controller (section 11).
- **Logging (17.14).** The service and controller log nothing about the phone or the token.
- Failed attempts are **not** audited. They are unauthenticated and writable by anyone, so auditing them would let an attacker grow the append-only table. The per-IP and per-order limits are the control for failures.

**Residual risk (Requirement 17, founder sign-off needed).** The only proof is the buyer's phone number, and the seller sees that number and the order id. Recovery is therefore refused in `PAID` and `DISPATCHED`, the two states in which the order view shows the delivery PIN, so a dishonest seller cannot recover the token, read the PIN and mark delivery without delivering. It is also refused in `RELEASABLE`, `PAID_OUT`, `REFUNDED`, `EXPIRED` and `CANCELLED`. A seller can still recover a token in `CREATED`, `DELIVERED` or `DISPUTED`, but nothing sensitive is exposed there. Accepted limitation: a buyer who loses the token while the order is `PAID` or `DISPATCHED` cannot get back in by phone and must use the saved receipt link (`/orders/{id}#t=<token>`), so the frontend must prompt the buyer to save it. Remaining mitigations: per-order (5 per hour) and per-IP (20 per hour) limits, token rotation (the real buyer's old link visibly stops working and they can recover again), and the audit row. Future options: a one-time code sent to the phone, or an admin-assisted reset.

### 13. Security configuration changes

```java
// SecurityConfig.securityFilterChain(...)  new parameter: ObjectProvider<RateLimitService> rateLimit
.authorizeHttpRequests(a -> a
    ...
    .requestMatchers("/api/v1/auth/**").permitAll()          // NEW: register, login, admin login
    .requestMatchers("/api/v1/seller/**").hasRole("SELLER")
    ...)
...
RateLimitService limiter = rateLimit.getIfAvailable();
if (limiter != null) http.addFilterAfter(new RateLimitFilter(limiter, mapper), CorsFilter.class);
http.addFilterBefore(new JwtAuthFilter(jwtSecret, resolver), UsernamePasswordAuthenticationFilter.class);
```

`ObjectProvider` keeps `AdminIdentityRoleResolutionPropertyTest` working: its test configuration imports `SecurityConfig` without a rate limiter bean, and the limiter is simply not added there. Every other rule stays as it is. A seller token on `/api/v1/admin/**` and an admin token on `/api/v1/seller/**` are still rejected by `hasRole` (13.5).

`GlobalExceptionHandler` gains one method, `@ExceptionHandler(RateLimitedException.class)`, that returns 429 with the standard `{ code, message }` body and a `Retry-After` header (`max(1, retryAfterSeconds)`). Spring chooses the most specific handler, so `handleApi` is untouched and every other `ApiException` behaves as before.

`ApiException.defaultMessage` gains two cases (it is an exhaustive switch and would not compile otherwise): `PRODUCT_LIMIT_EXCEEDED` -> "You can have at most 20 products." and `RATE_LIMITED` -> "Too many tries. Please wait and try again."

## Data Models

### Flyway migration `V2__mvp_auth_catalog.sql`

V1 is not edited. PostgreSQL runs the whole migration in one transaction (transactional DDL), so a failure part-way leaves `sellers`, `orders` and `products` exactly as they were and Flyway fails startup (4.7). `CREATE INDEX` (not `CONCURRENTLY`) is allowed inside that transaction.

```sql
-- V2: store name, WhatsApp phone and the lookup indexes for the auth and catalog endpoints.
-- Never edit this file after it has been applied; add a new V<n>__ file instead.

ALTER TABLE sellers ADD COLUMN store_name     VARCHAR(100);
ALTER TABLE sellers ADD COLUMN whatsapp_phone VARCHAR(20);

-- Existing rows: the store name starts as the display name; the phone stays NULL.
UPDATE sellers SET store_name = COALESCE(NULLIF(btrim(display_name), ''), 'Store');

ALTER TABLE sellers ALTER COLUMN store_name SET NOT NULL;

ALTER TABLE sellers ADD CONSTRAINT sellers_store_name_length
    CHECK (char_length(store_name) BETWEEN 1 AND 100);
-- Same pattern as OrderService / PhoneNormalizer: (+234|234|0), then 7, 8 or 9, then 0 or 1, then 8 digits.
ALTER TABLE sellers ADD CONSTRAINT sellers_whatsapp_phone_format
    CHECK (whatsapp_phone IS NULL OR whatsapp_phone ~ '^(\+234|234|0)[789][01][0-9]{8}$');

-- Legacy inserts (raw SQL that does not know about store_name) get the display name.
-- The application always supplies store_name itself; NOT NULL above is still enforced.
CREATE FUNCTION sellers_default_store_name() RETURNS trigger AS $$
BEGIN
    IF NEW.store_name IS NULL THEN
        NEW.store_name := COALESCE(NULLIF(btrim(NEW.display_name), ''), 'Store');
    END IF;
    RETURN NEW;
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER sellers_default_store_name
    BEFORE INSERT ON sellers
    FOR EACH ROW EXECUTE FUNCTION sellers_default_store_name();

-- Case-insensitive email uniqueness (V1 only has a case-sensitive UNIQUE on email).
CREATE UNIQUE INDEX uq_sellers_email_lower ON sellers (lower(email));
-- One seller per WhatsApp number; any number of sellers may have NULL.
CREATE UNIQUE INDEX uq_sellers_whatsapp_phone ON sellers (whatsapp_phone) WHERE whatsapp_phone IS NOT NULL;

-- V1 has no index on orders.seller_id.
CREATE INDEX idx_orders_seller_state    ON orders (seller_id, state);
CREATE INDEX idx_orders_seller_created  ON orders (seller_id, created_at DESC);
CREATE INDEX idx_products_seller_created ON products (seller_id, created_at DESC);
```

Notes:
- The V1 constraint `seller_bank_all_or_none` is untouched, so a write that sets only some bank columns is still rejected (4.6).
- `whatsapp_phone` is `VARCHAR(20)`, the same width as `orders.buyer_phone`; the longest valid value (`+2348012345678`) is 14 characters.
- Two existing sellers whose emails differ only by case would make `uq_sellers_email_lower` fail, and the transaction would roll the whole migration back. The app is unreleased, so this is acceptable and is the behaviour Requirement 4.7 asks for.
- The 100-row list does not use a `(seller_id, created_at DESC, id DESC)` index. Requirement 4.8 names the index it wants, and the extra `id` tie-break sorts at most a few rows.
- The trigger is a compatibility aid. If the seven integration test classes that insert sellers by raw SQL are later changed to set `store_name`, a V3 can drop it.

### Entity changes

| Class | Change |
|---|---|
| `Seller` | New columns `storeName` (`store_name`, not null, length 100) and `whatsappPhone` (`whatsapp_phone`, length 20). The existing 4-argument constructor stays and sets `storeName = displayName`, so tests that build a `Seller` do not change. A new constructor takes `storeName` and `whatsappPhone`. New methods: `updateProfile(fullName, storeName, whatsappPhone)`, `getStoreName()`, `getWhatsappPhone()`, and the existing `setBankDetails` is reused for the all-or-none rule. The password hash has a getter only. |
| `Admin` | No change. |
| `Product` | One more constructor that accepts `createdAt`. |
| `Order` | `replaceAccessTokenHash(String)` as in section 12. |

### Repository changes

```java
public interface SellerRepository extends JpaRepository<Seller, UUID> {
    Optional<Seller> findByEmail(String email);                                  // existing
    @Query("select s from Seller s where lower(s.email) = :email") Optional<Seller> findByEmailLower(@Param("email") String email);
    Optional<Seller> findByWhatsappPhone(String whatsappPhone);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select s from Seller s where s.id = :id") Optional<Seller> findByIdForUpdate(@Param("id") UUID id);
}
public interface AdminRepository extends JpaRepository<Admin, UUID> {
    Optional<Admin> findByEmail(String email);                                   // existing
    @Query("select a from Admin a where lower(a.email) = :email") Optional<Admin> findByEmailLower(@Param("email") String email);
}
public interface ProductRepository extends JpaRepository<Product, UUID> {
    Optional<Product> findByIdAndActiveTrue(UUID id);                            // existing, still used by OrderService
    long countBySellerId(UUID sellerId);
    Optional<Product> findByIdAndSellerId(UUID id, UUID sellerId);
    List<Product> findBySellerIdOrderByCreatedAtDescIdDesc(UUID sellerId);
    @Query("...") Optional<PublicProductView> findPublicById(@Param("id") UUID id);
}
```

### API surface

| Method and path | Caller | Success | Notes |
|---|---|---|---|
| `POST /api/v1/auth/register` | public, rate limited | 201 `SellerAuthResponse` | Req 1 |
| `POST /api/v1/auth/login` | public, rate limited | 200 `SellerAuthResponse` | Req 2 |
| `POST /api/v1/auth/admin/login` | public, rate limited | 200 `AdminAuthResponse` | Req 2 |
| `GET /api/v1/seller/profile`, `PUT /api/v1/seller/profile` | seller | 200 `SellerProfile` | Req 5 |
| `POST /api/v1/seller/products` | seller | 201 `SellerProductView` | Req 7 |
| `POST /api/v1/seller/products/batch` | seller | 201 `SellerProductView[]` in request order | Req 7 |
| `PUT /api/v1/seller/products/{id}`, `GET /api/v1/seller/products` | seller | 200 | Req 8 |
| `GET /api/v1/seller/orders`, `GET /api/v1/seller/orders/{id}` | seller | 200 | Req 9, 10 |
| `GET /api/v1/seller/dashboard` | seller | 200 `DashboardSummary` | Req 15 |
| `POST /api/v1/orders/{id}/recover-token` | public, rate limited | 200 `RecoverTokenResponse` | Req 17 |
| `GET /api/v1/products/{id}`, `GET /api/v1/orders/{id}` | existing | unchanged plus new fields | Req 11, 12 |

Lists and the batch response are bare JSON arrays, like the existing admin payout queue. The batch **request** is `{ "products": [ ... ] }`.

### DTOs (seller and public types are separate)

| Type | Fields | Seen by |
|---|---|---|
| `SellerAuthResponse` | `token`, `profile: SellerProfile` | the seller |
| `AdminAuthResponse` | `token`, `profile: AdminProfile(id, email)` | the admin |
| `SellerProfile` | `id`, `email`, `fullName`, `storeName`, `whatsappPhone`, `bankName`, `accountNumber`, `accountName` (nullable), `createdAt` | the seller |
| `SellerProductView` | `id`, `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, `active`, `createdAt` | the seller only (TypeScript `SellerProduct`) |
| `PublicProductView` | `id`, `name`, `description`, `imageUrl`, `priceKobo`, `sellerStoreName` | anyone, **no floor price** |
| `SellerOrderSummary`, `SellerOrderDetail` | see section 8 | the owning seller |
| `DashboardSummary` | four `long` fields | the seller |
| `OrderView` | existing fields, plus `productName`, `productImageUrl`, `sellerStoreName` | the buyer with the token |
| `RecoverTokenResponse` | `accessToken` | the buyer, once |

Money is `long` kobo, timestamps are `Instant` written as ISO-8601 UTC with `Z`. The matching TypeScript types go into `frontend/kiosq/src/types/api.ts` by the existing sync hook.

### Configuration and environment variables

`application.properties` additions:

```properties
# JWT lifetimes (ISO-8601 durations)
kiosq.security.jwt-seller-ttl=${JWT_SELLER_TTL:PT24H}
kiosq.security.jwt-admin-ttl=${JWT_ADMIN_TTL:PT8H}
# Cloudinary cloud name: no default, startup fails when missing (every profile)
kiosq.cloudinary.cloud-name=${CLOUDINARY_CLOUD_NAME:}
# First admin (both blank = no seed)
kiosq.admin.initial-email=${INITIAL_ADMIN_EMAIL:}
kiosq.admin.initial-password=${INITIAL_ADMIN_PASSWORD:}
# Client IP behind the platform proxy
server.forward-headers-strategy=native
# Rate limits: see section 11 (plain keys, no ${VAR})
```

| File | Change |
|---|---|
| `backend/kiosq/.env.example` | Add `JWT_SELLER_TTL=`, `JWT_ADMIN_TTL=`, `CLOUDINARY_CLOUD_NAME=`, `INITIAL_ADMIN_EMAIL=`, `INITIAL_ADMIN_PASSWORD=` (names only). Add a comment explaining that rate limits are overridden with `KIOSQ_RATELIMIT_*` variables. `EnvExampleTest` passes because every new `${VAR` is listed and no line has a value. |
| `backend/render.yaml` | `INITIAL_ADMIN_EMAIL`, `INITIAL_ADMIN_PASSWORD` and `CLOUDINARY_CLOUD_NAME` with `sync: false`. `JWT_SELLER_TTL` (`PT24H`) and `JWT_ADMIN_TTL` (`PT8H`) with plain values. |
| `application-local.properties` | No Cloudinary default. A developer sets `CLOUDINARY_CLOUD_NAME` in `.env`. This keeps Requirement 6.9 true in every profile. |
| `AbstractPostgresIT` | `DynamicPropertySource` adds `kiosq.cloudinary.cloud-name=kiosq-test`. The class also gets `@TestPropertySource(properties = {...})` with very high rate limits. See the testing section for why this is not a `DynamicPropertySource`. |
| Startup validators | `CloudinaryProperties` (all profiles), `JwtIssuer` TTL parsing (all profiles), `RateLimitProperties` (all profiles). A new `AuthCatalogStartupValidationTest` in the style of `ProdStartupValidationTest` checks each failure names its variable and never echoes a value. |

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system-essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

PBT applies to the pure rules (normalisers, validators, the token bucket and store, rule matching, the seed decision, JWT issuing), to the SQL read queries (against real PostgreSQL with generated rows), and to the recovery and batch logic (against in-memory fakes). It does not apply to Flyway DDL, concurrent registration, CORS, startup wiring or real BCrypt cost. Those use integration tests (see Testing Strategy).

Reflection done before writing the list: the login-throttle criteria (2.14, 16.18 to 16.26, 14.13) are one property over a fake clock and a spy encoder (Property 22). The registration and profile field rules (1.2, 1.5, 5.2, 5.12) share one validator and are one property. The three strict-integer criteria (6.4, 6.6, 13.3) are one property. The order-list, order-detail and isolation criteria (9.1 to 9.4, 10.1 to 10.4, 10.7, 10.8) are all answered by comparing the SQL to an independent oracle over generated rows, so they are one property. The five dashboard formulas (15.2 to 15.10) are one property. The four rate-limit rules (16.2 to 16.6) differ only in their table row, so rule matching and keys are one property and bucket arithmetic (16.1, 16.8, 16.15) is another. Recovery criteria 17.1, 17.5, 17.7 to 17.9, 17.11 and 17.12 are one property over generated orders. The "no secret in a response" criteria (1.10, 5.9, 9.6, 10.5, 10.6, 11.2, 12.4, 15.11) are one reflection-based property over every new DTO.

### Property 1: Phone normalisation matches the legacy rule and is idempotent

*For any* string `s`, `PhoneNormalizer.normalize(s)` equals the result of the old `OrderService` rule (remove spaces and dashes, accept only `^(\+234|234|0)[789][01]\d{8}$`, else null). *For any* `s` with a non-null result `n`, `normalize(n)` equals `n`. Generators mix valid numbers in the three prefix forms, inserted spaces and dashes, letters, a leading or trailing newline, Unicode digits and over-long strings.

**Validates: Requirements 1.4, 2.1, 5.2, 17.2, 13.7**

### Property 2: Email normalisation is trim, lowercase, shape check and idempotent

*For any* string `s`, `EmailNormalizer.normalize(s)` is non-null if and only if the trimmed value has the shape `local@domain.tld` with no whitespace and at most 254 characters, and then it equals the trimmed value lowercased with `Locale.ROOT`. *For any* non-null result `n`, `normalize(n)` equals `n`.

**Validates: Requirements 1.3, 2.1**

### Property 3: Account field validation accepts exactly the valid values and names the first invalid field

*For any* registration or profile body (fields of mixed JSON types, blank and over-long strings, multi-byte passwords), the validator accepts it if and only if `fullName` and `storeName` are text with 1 to 100 code points after stripping, the email normalises, the phone normalises, and the password has at least 8 characters and at most 72 UTF-8 bytes. A rejected body gives `VALIDATION_ERROR` whose message names the first invalid field in the order `fullName`, `storeName`, `email`, `whatsappPhone`, `password`, and creates or changes nothing. The password is stored unchanged, including leading and trailing spaces. The password rule is the Valid_Password rule: at least 8 characters and at most 72 UTF-8 bytes, tested with multi-byte characters (for example 36 two-byte characters pass, 37 fail, and 7 four-byte characters fail on length), and a rejected password gives `VALIDATION_ERROR` naming `password`.

**Validates: Requirements 1.2, 1.5, 5.2, 5.12, 1.12, 14.14**

### Property 4: Bank details are all or none and well formed

*For any* combination of the three bank fields (each absent, null, blank, valid or invalid), the profile update is accepted if and only if all three are absent (details cleared) or all three are present with `bankName` 1 to 100 characters, `accountNumber` exactly 10 ASCII digits and `accountName` 1 to 100 characters after trimming. A rejected update names the invalid field and leaves the stored seller, including bank details, unchanged.

**Validates: Requirements 5.3, 5.4, 5.5, 5.12**

### Property 5: Login failures are indistinguishable and always do one BCrypt comparison

*For any* identifier (email, phone, garbage) and password, with the Login_Throttle not exhausted, when the account does not exist, or exists and the password is wrong, or the password is over 72 bytes, the login returns the same status, error code and message, and a spy `PasswordEncoder` records exactly one `matches` call. *For any* credentials where `identifier`, `email` or `password` is absent, not a string, empty after trimming or over 254 characters, the result is `VALIDATION_ERROR` and the spy records zero `matches` calls and the repositories record zero lookups.

**Validates: Requirements 2.3, 2.4, 2.5, 2.12, 2.13**

### Property 6: Issued JWTs are accepted by the existing filter with the right role only

*For any* subject UUID, role and positive TTL, the token from `JwtIssuer.issue` carries `sub` equal to the id, `role` equal to the role and `exp - iat` equal to the TTL for that role. `JwtAuthFilter` authenticates it as `SellerPrincipal` or `AdminPrincipal` when the id exists in the matching table. A SELLER token on an `/api/v1/admin/**` path and an ADMIN token on an `/api/v1/seller/**` path are rejected with 403, and an expired token with 401. *For any* TTL string, `parseTtl` accepts it if and only if it is a positive ISO-8601 duration, and its error message names the variable and does not contain the value.

**Validates: Requirements 2.7, 2.8, 2.9, 13.5**

### Property 7: Initial admin seed decision

*For any* pair of strings (email, password), `InitialAdminSeedPlan.decide` returns `SKIP_UNSET` if both are blank, `WARN_PARTIAL` naming the missing variable if exactly one is blank, `WARN_INVALID` naming each invalid variable if the email is not a valid address of at most 254 characters or the password is under 8 characters or over 72 UTF-8 bytes, and `SEED` otherwise. The decision text never contains the password.

**Validates: Requirements 3.4, 3.5, 3.6, 3.7**

### Property 8: Product input validation accepts exactly the valid inputs

*For any* product JSON object (generated field by field, with valid values and mutations such as a numeric name, a name of 0, 150 or 151 code points, whitespace-only names, 2,000 and 2,001 character descriptions), `ProductInputValidator.validate` accepts it if and only if an independent oracle says every rule holds. A rejected input throws `VALIDATION_ERROR` naming the first failing field in the order `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, `active`, with the batch prefix `products[i].` when one is given. The stored name is the stripped name, and an absent or null description becomes the empty string.

**Validates: Requirements 6.1, 6.2, 6.7, 7.5, 8.4**

### Property 9: Kobo fields accept only JSON integers in range

*For any* JSON value for `askingPriceKobo` or `floorPriceKobo` (integer, decimal such as `100.0`, exponent such as `1e3`, string, boolean, null, array, a number above `Long.MAX_VALUE`, zero, negative), the validator accepts an asking price if and only if the node is an integral number with `0 < value <= maxOrderKobo`, and a supplied floor price if and only if it is an integral number with `0 < floor <= asking`. No value is converted from a string, a decimal or an exponent.

**Validates: Requirements 6.4, 6.6, 13.3**

### Property 10: Floor price default and update semantics

*For any* valid product input, an absent or null `floorPriceKobo` yields a floor equal to the asking price, and a supplied floor is stored as supplied. *For any* stored product and valid update, an omitted `active` leaves `active` unchanged, a supplied boolean sets it, and `id`, `sellerId` and `createdAt` in the body never change the stored values.

**Validates: Requirements 6.5, 6.8, 8.2**

### Property 11: Cloudinary URL validation

*For any* generated URL, `CloudinaryImageUrlValidator.isValid` is true if and only if the scheme is `https`, the whole authority is `res.cloudinary.com` (case-insensitive), there is no fragment, the path starts with `/<cloudName>/image/upload/` (cloud name case-sensitive) followed by at least one segment and no empty segment, no segment decodes to `..`, and there is no backslash raw or decoded. Generated valid URLs are accepted. Every mutation class is rejected: another cloud name, a cloud name that is a prefix or different case, `res.cloudinary.com.evil.com`, userinfo, an explicit port, a trailing-dot host, `http`, `ftp`, a fragment, `..`, `%2e%2e`, `.%2E`, a backslash, `%5C`, a missing segment after `/image/upload/`, and lengths over 2,048. A query string does not change the result.

**Validates: Requirements 6.3, 14.8**

### Property 12: Batch creation is all or nothing and respects the cap

*For any* existing product count `e` from 0 to 20 and any batch of 0 to 25 items with invalid items placed at random, the create succeeds if and only if the batch has 1 to 20 items, every item is valid, and `e + n <= 20`. On success the products come back in request order and the seller's count is `e + n`. On any failure the seller's count is still `e`, and the error is `VALIDATION_ERROR` (naming `products[i].<field>` of the first invalid item) before `PRODUCT_LIMIT_EXCEEDED`, and a batch ending at exactly 20 is accepted. A forced failure while saving item `k` leaves the count at `e`.

**Validates: Requirements 7.2, 7.4, 7.5, 7.6, 7.8, 14.2**

### Property 13: Sellers cannot see or change each other's products

*For any* two sellers A and B with generated products, B reading, updating or listing never returns or changes a product of A, and a `PUT` or read of A's product id by B returns exactly the status and body returned for a random nonexistent id and for a malformed id. The seller id comes only from the principal: a body or query carrying A's id has no effect when B calls.

**Validates: Requirements 5.8, 8.3, 8.5, 14.3**

### Property 14: Seller order queries equal an independent oracle

*For any* generated set of orders for two sellers (all ten states, 0 to 150 orders, fee values, locked and unlocked PIN flags, ties in `created_at`), run against real PostgreSQL: the list returns exactly the requesting seller's orders in the seven visible states, sorted by `created_at` descending then `id` descending, at most 100, with an empty list when there are none. The detail returns, for an owned visible order, the oracle's fields with `payoutKobo = itemPrice - sellerFee` and `pinLocked` equal to the stored flag. For another seller's order, an unpaid order (`CREATED`, `EXPIRED`, `CANCELLED`), a nonexistent id and a malformed id, the service gives the same `NOT_FOUND` response. The visible-state constant equals the enum values minus the three unpaid states.

**Validates: Requirements 9.1, 9.2, 9.3, 9.4, 10.1, 10.2, 10.3, 10.4, 10.7, 10.8, 14.3**

### Property 15: Dashboard equals an independent oracle

*For any* generated set of orders for two sellers (all states, 0 to 150 orders, amounts up to the maximum order value and including values near it), run against real PostgreSQL, `DashboardQueryRepository.summarize` returns exactly: `lockedInEscrowKobo` as the sum of `item_price - seller_fee` over `PAID`, `DISPATCHED`, `DELIVERED` and `DISPUTED` orders; `availablePayoutKobo` as the same sum over `RELEASABLE`; `awaitingPinCount` as the count of `DISPATCHED` (locked ones included); `dealsCompletedCount` as the count of `PAID_OUT`. `CREATED`, `EXPIRED`, `CANCELLED` and `REFUNDED` orders contribute nothing. All four values are zero, never null, when there are no counted orders, and adding or changing the other seller's orders never changes the result.

**Validates: Requirements 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 15.8, 15.9, 15.10, 14.7**

### Property 16: Token bucket never over-admits and reports the right wait

*For any* capacity from 1 to 1,000, period from 1 second to 24 hours and any sequence of call times from a fake clock (including bursts, gaps longer than the period and equal timestamps), the number of admitted calls in any window never exceeds `capacity` plus the tokens refilled in that window, a full bucket admits exactly `capacity` immediate calls, and after a denial the `Retry-After` value is a whole number of seconds, at least 1, equal to `ceil` of the time until one token exists (calling again after exactly that time admits). *For any* N threads from 2 to 64 calling one bucket at the same fake instant, at most `capacity` are admitted.

**Validates: Requirements 16.1, 16.8, 16.15, 14.9**

### Property 17: Bucket store is bounded and eviction loses nothing

*For any* sequence of up to 25,000 key and time events with a small test cap, the store never holds more than the cap. When the cap is reached, buckets that are full or idle past the eviction time are removed oldest-last-access first and the new key is admitted. When nothing is evictable, the new key gets `STORE_FULL` (the filter answers 429) and existing keys keep working. A key evicted and later recreated behaves as a fresh full bucket, which equals what its refilled state would have been.

**Validates: Requirements 16.13, 16.14**

### Property 18: Rule matching and keys

*For any* HTTP method, path and remote address, `RateLimitService.check` applies a rule if and only if the request matches one of the four rules in the table, and paths outside them (order creation, product endpoints, health) are never limited. The `recover` rule consumes one IP token and one order token on every attempt, admits only when both have capacity, and uses the same order bucket for every spelling of one order UUID (upper case, lower case, short forms such as `0-0-0-0-1`) and for orders that do not exist. A client-supplied `X-Forwarded-For` header never changes the key, because the key is the remote address only. Two different remote addresses never share an `auth`, `deliver` or `webhook` bucket.

**Validates: Requirements 16.2, 16.3, 16.4, 16.5, 16.6, 16.11, 16.12**

### Property 19: Token recovery

*For any* generated order (all ten states, random buyer phone, random stored token) and any submitted phone: if the order is in `CREATED`, `DELIVERED` or `DISPUTED` (`RECOVERY_ALLOWED_STATES`) and the normalised phone equals the stored buyer phone, the call returns a new token. The old token then fails `TokenService.matches`, the new token passes, exactly one `ORDER_TOKEN_RECOVERED` audit row exists with no token, phone or PIN in its details, the response contains no PIN, and the order's state, ledger entries, PIN columns and every column other than the token hash are unchanged. In every other case (unknown order, malformed id, any of the seven blocked states `PAID`, `DISPATCHED`, `RELEASABLE`, `PAID_OUT`, `REFUNDED`, `EXPIRED`, `CANCELLED` even with the correct phone, different phone, same number in a different spelling) the result is `FORBIDDEN` with the identical status and body, no audit row, and the stored hash is unchanged. A spy on the phone comparison records exactly one comparison per validated request in every case, including a missing order. *For any* body that is not an object, has no text `buyerPhone`, or has an invalid phone, the result is `VALIDATION_ERROR` and the order repository records no lookup. Recovering N times in a row leaves only the last token valid.

**Validates: Requirements 17.1, 17.3, 17.5, 17.6, 17.7, 17.8, 17.9, 17.11, 17.12, 14.10**

### Property 20: New response types never carry secrets

*For any* generated instance of every response type added or changed by this feature (`SellerAuthResponse`, `AdminAuthResponse`, `SellerProfile`, `SellerOrderSummary`, `SellerOrderDetail`, `DashboardSummary`, `PublicProductView`, `OrderView`, `RecoverTokenResponse`), the serialised JSON contains none of: a password or hash, a delivery PIN or PIN ciphertext (except `OrderView.deliveryPin` under the existing rule), an access token hash, a payment reference, a checkout link, a seller fee value (`sellerFeeKobo`) in any buyer or public response type, any fee value in `PublicProductView` (the only fee value allowed on the buyer side is `buyerFeeKobo` in `OrderView`, because the buyer is shown the fee as a labelled line, see docs/decisions.md D-001), a failed-attempt count. It contains `floorPriceKobo` only in `SellerProductView`, bank fields only in `SellerProfile`, and the seller's phone and email in no public or buyer type. A reflection scan of the `*.dto` packages fails the build if a public or buyer type gains a component named `floorPriceKobo`, `passwordHash`, `pin*`, `accessTokenHash` or `paymentReference`.

**Validates: Requirements 1.10, 5.9, 9.6, 10.5, 10.6, 11.2, 12.4, 15.11, 14.4**

### Property 21: Serialisation conventions

*For any* generated `Instant`, amount and optional field in the new DTOs, timestamps serialise as ISO-8601 UTC strings ending in `Z` and parse back to the same instant, kobo values serialise as JSON integers, null optional timestamps and `productImageUrl` are omitted from order summaries and details, bank fields are present as `null` in `SellerProfile`, and the new error codes `PRODUCT_LIMIT_EXCEEDED` and `RATE_LIMITED` serialise as exactly `{ "code", "message" }` with no stack trace, class name, SQL or path.

**Validates: Requirements 9.5, 13.1, 13.4, 5.1**

### Property 22: Login throttle

*For any* generated sequence of login attempts (identifiers from a small pool mixing emails, phones and the shared invalid-identifier key, in the `SELLER` and `ADMIN` realms, with correct and wrong passwords, validation failures, and clock steps from 0 to 30 minutes), driven through `AuthService` with a fake clock and a spy `PasswordEncoder`:
- No Login_Identifier_Key has more than 10 attempts evaluated (reserved, looked up and compared) in any 15-minute window, and N concurrent threads (2 to 64) on one key cause at most 10 `matches` calls.
- The 11th attempt inside the window returns `RATE_LIMITED` with `Retry-After` a whole number of seconds, at least 1, equal to the time until the oldest attempt leaves the window, even when its password is correct, and for it the spy records zero `matches` calls and the repositories record zero lookups.
- A successful login clears the key, so the next 10 attempts are evaluated again.
- A request that ends in 400 consumes no allowance, a request that ends in 401 consumes one whether the account exists or not (the observable sequence of outcomes is identical for a known and an unknown identifier), and an exception thrown after the reservation but before the outcome returns the allowance.
- The allowance returns after the window passes.
- The seller and admin realms never share an allowance, and the stored map key is the SHA-256 hex of the realm and key, never the identifier.
- The store never holds more than its cap, evicts idle or fully expired entries oldest-first, and returns `RATE_LIMITED` when nothing can be evicted.

**Validates: Requirements 2.14, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23, 16.24, 16.25, 16.26, 14.13**

## Error Handling

| Situation | Behaviour |
|---|---|
| Register, profile or product field invalid | 400 `VALIDATION_ERROR`, message names the field (batch: `products[3].askingPriceKobo ...`). Nothing is written. |
| Body missing, not JSON, wrong content type, JSON that is not an object | 400 `VALIDATION_ERROR` with the generic message (existing handler for `HttpMessageNotReadableException` and `HttpMediaTypeNotSupportedException`). |
| Duplicate email or WhatsApp phone, including a concurrent duplicate | 409 `CONFLICT`, message names `email` or `whatsappPhone`. The unique-violation exception is caught outside the transaction and mapped by constraint name. Never 500. |
| Unknown constraint violation during register or profile update | 500 `INTERNAL_ERROR` (generic message, detail in the server log only). |
| Login: unknown account or wrong password | 401 `UNAUTHORIZED`, one message for both. |
| Login: blank, non-string or over-long credentials | 400 `VALIDATION_ERROR`, no lookup, no BCrypt. |
| No JWT, invalid or expired JWT on `/api/v1/seller/**` | 401 `UNAUTHORIZED` (existing entry point). |
| ADMIN token on a seller path, SELLER token on an admin path | 403 `FORBIDDEN` (existing access-denied handler). |
| Seller token whose `sub` is not in `sellers` when creating products | 401 `UNAUTHORIZED` (from the locked seller lookup). |
| Product or order not owned, missing, unpaid or malformed id (seller endpoints) | 404 `NOT_FOUND`, identical message and body in every case. |
| More than 20 products in total | 422 `PRODUCT_LIMIT_EXCEEDED`. Validation errors win when both apply. |
| Database error while saving a batch | Whole transaction rolls back, 500 `INTERNAL_ERROR`. |
| Rate limit exceeded | 429 `RATE_LIMITED` with `Retry-After` (whole seconds, at least 1), written by the filter with the CORS headers already present. The body is never read and nothing is changed. |
| Bucket store full and nothing evictable | 429 `RATE_LIMITED`, `Retry-After: 60`. |
| Login: identifier has used its 10 failures in 15 minutes | 429 `RATE_LIMITED` with `Retry-After` from `RateLimitedException` and `GlobalExceptionHandler`, no account lookup, no BCrypt, even for a correct password. 400 and 429 outcomes record no failure. |
| Login throttle store full and nothing evictable | 429 `RATE_LIMITED`, `Retry-After: 60`. |
| Recover-token: bad body or phone | 400 `VALIDATION_ERROR`, no lookup. |
| Recover-token: unknown or malformed id, wrong phone, or order state `PAID`, `DISPATCHED`, `RELEASABLE`, `PAID_OUT`, `REFUNDED`, `EXPIRED` or `CANCELLED` | 403 `FORBIDDEN`, one body for all of them, no write, no audit row, no rotation. Success only in `CREATED`, `DELIVERED` and `DISPUTED`. |
| Dashboard or order query fails | Error shape, never a partial list or summary. |
| Initial admin seed: invalid, partial or race lost | WARN or INFO line with variable names only, startup continues. A database error during the seed is logged as one WARN without values. |
| Startup: `CLOUDINARY_CLOUD_NAME`, `JWT_SELLER_TTL`, `JWT_ADMIN_TTL`, a rate-limit setting is missing or invalid | Startup fails and the message names the variable or property. The value is never echoed. |

Logging rule (unchanged and extended): never log passwords, hashes, JWTs, order tokens, PINs, phone numbers from recovery, request bodies or Flutterwave keys. The rate limiter logs at most the rule id and a hashed IP prefix, at most once per rule per minute.

## Testing Strategy

PBT applies to the pure and SQL-level rules listed above. It does not apply to Flyway DDL, concurrent registration, the seed race, CORS headers, filter ordering or BCrypt timing. Those use example and integration tests.

### Tools

- JUnit 5 and jqwik 1.9.2, as already in the pom. No property framework is written by hand. No new dependency is needed.
- Testcontainers PostgreSQL through the existing `AbstractPostgresIT` container for integration tests and for the SQL properties.
- `MutableClock` (existing) for services that take a `Clock`. A fake `LongSupplier` for the rate limiter.
- In-memory fakes in the style of `InMemoryOrderRepository` for the batch, isolation and recovery properties. A spy `PasswordEncoder` for login.

### Property test rules

- Each property above is implemented by exactly one jqwik `@Property` method and tagged `// Feature: 02-mvp-auth-catalog, Property N: <title>`.
- Minimum tries follow the requirements: 500 for Properties 3, 8 to 11 and 15 and 16 (and 14.1, 14.7, 14.8, 14.14); 200 for Properties 12, 13, 14, 17, 19 and 22 (Requirement 14.2, 14.3, 14.9, 14.10, 14.13); at least 100 for all others. Property 15 uses 500 tries with at most 40 orders per try so the run stays fast.
- SQL properties (14, 15) use a small `SharedPostgres` holder (the container start moved out of `AbstractPostgresIT`'s static block into a reusable class), run Flyway once, build `SellerOrderQueryRepository` and `DashboardQueryRepository` over a `JdbcTemplate`, and truncate `orders` and `products` in `@BeforeTry`. No Spring context is needed because these classes take only a `JdbcTemplate`.
- Oracles are written independently from the production code (for example the dashboard oracle sums with `BigInteger` in Java over the generated rows, and the Cloudinary oracle builds URLs from parts).
- `jqwik.database` is already enabled in `junit-platform.properties`, so failing seeds replay and the report shows the seed and the shrunk input (14.6).
- No test uses the network.

### Rate limits in tests

`AbstractPostgresIT` gains `@TestPropertySource(properties = {"kiosq.ratelimit.auth.capacity=100000", ...})` with very high capacities for every rule and `kiosq.ratelimit.login-failures.max=100000` (the production defaults of 60 per minute and 10 failures would otherwise break tests that log in repeatedly), and `DynamicPropertySource` adds `kiosq.cloudinary.cloud-name=kiosq-test`. High limits are **not** put in `DynamicPropertySource`. A dynamic property has higher precedence than an inline `@TestPropertySource`, so a subclass could not lower it. With inline `@TestPropertySource` on the base class, a subclass annotation with the same keys wins, so `RateLimitIT` overrides only the limits it wants to hit (16.17, 14.12). `RateLimitIT` sets `kiosq.ratelimit.auth.capacity=60` and `kiosq.ratelimit.login-failures.max=10` (the production defaults) to prove the two boundaries.

### Unit and integration tests (examples, edge cases, integration)

| Area | Tests |
|---|---|
| Migration (Testcontainers) | Migrate to V1, insert sellers, migrate to V2: `store_name` backfilled from `display_name`, `whatsapp_phone` NULL, NOT NULL enforced, V1 checksum unchanged. Check constraints reject a 101-character store name and a bad phone. Two NULL phones are allowed, two equal phones are not. Emails differing only by case are rejected. Three new indexes exist in `pg_indexes`. A forced failure (two existing emails that differ by case) leaves `sellers` without the new columns. A legacy raw insert without `store_name` gets the display name. `seller_bank_all_or_none` still rejects partial bank details. |
| Register and login | Register then login by email, register then login by phone, duplicate email differing only in case, duplicate phone, 8 concurrent identical registrations (exactly one 201, the rest 409, no 500), admin login, seller credential on admin login and the reverse, stored hash starts with `$2`, extra body fields ignored. |
| Initial admin seeder | Seeds when empty and both variables valid. Skips when an admin exists. Skips when both unset (INFO). WARN when only one is set. WARN when invalid. Two seeder instances on two threads leave one row. Log capture shows no password. |
| Products | Create, batch of 20, batch of 21 (400), batch whose 4th item is invalid (400 naming `products[3]...`, count unchanged), cap boundary at exactly 20, concurrent creates at the cap (count never above 20), update, hide with `active:false` then public 404, list ordering, other seller gets 404. |
| Profile | GET with null bank fields, PUT with all bank fields, PUT clearing them, partial bank fields (400), duplicate phone (409), extra fields ignored. |
| Seller orders and dashboard | List and detail for each state, unpaid orders hidden, no forbidden fields in the JSON, dashboard against seeded orders, 401 without token, 403 with an admin token on every new seller path. |
| Enrichment | `GET /api/v1/products/{id}` has the old fields and `sellerStoreName`, still has `"description": null` when it is null, and has no floor price. `GET /api/v1/orders/{id}` has the three new fields after a store rename, omits them when the lookup is empty, and gives `FORBIDDEN` without them for a bad token. |
| Login throttle (`LoginThrottleIT`, part of `RateLimitIT` config) | Ten wrong passwords for one seller identifier give ten 401. The 11th request returns 429 `RATE_LIMITED` with `Retry-After`, and still 429 when it carries the correct password. A success before the 10th failure clears the count. Unknown identifiers throttle the same way. A 400 (blank password) between attempts does not count. Admin and seller keys are independent. Phone and email spellings of the same normalised key share one allowance. |
| Per-IP auth limit (`RateLimitIT`) | With the production default of 60 per minute on `/api/v1/auth/**`, the 60th request from one address is admitted and the 61st gets 429 with `Retry-After`. |
| Rate limiting (`RateLimitIT`) | 429 with `Retry-After` and `RATE_LIMITED` on each of the four path groups with lowered limits. The 429 response carries `Access-Control-Allow-Origin` for the allowed origin and none for another origin. An invalid JSON body past the limit still gets 429 (limiter runs before body parsing). Order creation and product endpoints are never limited. A client `X-Forwarded-For` header does not change the bucket. |
| Token recovery | Success with rotation in each of `CREATED`, `DELIVERED` and `DISPUTED` (old token rejected, new accepted, exactly one `ORDER_TOKEN_RECOVERED` audit row, no PIN in the response). With the correct phone, the identical 403 `FORBIDDEN` body in each of the seven blocked states `PAID`, `DISPATCHED`, `RELEASABLE`, `PAID_OUT`, `REFUNDED`, `EXPIRED` and `CANCELLED`, with no audit row and an unchanged token hash. Uniform 403 for unknown order and wrong phone, 400 for bad body, two concurrent recoveries leave the last committed token valid, 429 after the per-order limit. |
| Startup validation (`ApplicationContextRunner`) | Missing or invalid `CLOUDINARY_CLOUD_NAME`, `JWT_SELLER_TTL`, `JWT_ADMIN_TTL`, and a non-positive rate-limit property each fail startup naming the variable or property and never echo the value. |
| Config files | `EnvExampleTest` still passes with the new variables. A new test reads `render.yaml` and checks the three `sync: false` entries. |
| Log capture | `SensitiveLogCaptureTest` is extended to register, login (good and bad), recovery and a 429, and asserts no password, hash, JWT, order token, PIN or phone appears. |

### Impact on existing tests

| Existing test or class | Effect |
|---|---|
| `TokenServiceTest` (calls `OrderService.normalizePhone`) | Unchanged. The method remains and delegates. |
| `SensitiveLogCaptureTest`, `PinSecrecyPropertyTest` (construct `OrderViewService` with 4 arguments) | Unchanged. The 4-argument constructor remains. |
| `ResponseFormatPropertyTest` (builds `OrderView` and `PublicProductView`) | Unchanged. The old constructors remain. |
| `AdminIdentityRoleResolutionPropertyTest` (imports `SecurityConfig` without a limiter bean) | Unchanged. `ObjectProvider<RateLimitService>` is empty there. |
| Seven ITs with raw `INSERT INTO sellers (id, email, password_hash, display_name)` | Unchanged. The V2 trigger fills `store_name`. |
| `AbstractPostgresIT` | Two additions (Cloudinary property, inline high rate limits). |
| `EnvExampleTest`, `ProdStartupValidationTest`, `CorsPolicyTest` | Unchanged and still pass. |

## Security Mapping

| Steering rule (`security.md`, `tech.md`, `product.md`) | How this design meets it |
|---|---|
| Seller id always from the JWT `sub`, never body, path or query | Every new seller endpoint takes `@AuthenticationPrincipal SellerPrincipal`. Every SQL statement and finder filters on that id. Property 13 and 14 test it. |
| A seller token never works on admin paths and the reverse | `SecurityConfig` rules unchanged. `JwtIssuer` sets the role claim, `PrincipalResolver` checks exactly one table. Property 6. |
| Hash passwords with BCrypt | `BCryptPasswordEncoder(10)`. 72-byte limit enforced. The hash has no DTO component. |
| Uniform errors, no account enumeration | Login 401 is one message with one dummy BCrypt comparison. Recovery and seller-order 404 or 403 are uniform. Rate-limit buckets are consumed whether or not an order exists. |
| Constant-time comparison for secrets | Token hash compare already uses `MessageDigest.isEqual`. Phone compare in recovery uses it too. |
| Never expose the floor price | `floorPriceKobo` exists only in `SellerProductView` and the seller's `ProductInput`. `PublicProductView` and `OrderView` have no such component. Property 20 includes a reflection scan. |
| Never expose the PIN to sellers or admins, never log it | Seller order SQL never selects `pin_*`. `SellerOrderDetail` has only `pinLocked`. Recovery never returns or audits the PIN. |
| Cloudinary URLs: only `https://res.cloudinary.com/${CLOUDINARY_CLOUD_NAME}/image/upload/...` | `CloudinaryImageUrlValidator` (whole-authority match, segment match, dot-segment and backslash checks). The cloud name comes only from `CLOUDINARY_CLOUD_NAME` and the app will not start without it. |
| Money as integer kobo, never floats, prices validated server-side | Strict `JsonNode` integer reading, `long` throughout, `FeeProperties.maxOrderKobo` as the cap. |
| Rate limiting on auth, recover-token, deliver, webhook | `RateLimitFilter` with the four rules (auth 60 per minute per IP), per-IP key from `getRemoteAddr()` after Tomcat's `RemoteIpValve`, bounded memory, 429 `RATE_LIMITED` with `Retry-After`. |
| Login throttle: 10 failed attempts per 15 minutes per email or phone, whatever the IP | `LoginThrottle` called by `AuthService`: reserve before BCrypt, success clears, only 401 outcomes consume, SHA-256 keys, bounded store, 429 with `Retry-After` through `RateLimitedException`. |
| Recovery blocked while PAID or DISPATCHED (and in the other five states), same body as a wrong phone | `RecoverTokenService` allows only `RECOVERY_ALLOWED_STATES = {CREATED, DELIVERED, DISPUTED}`, checks the state after the constant-time phone compare, and throws one `FORBIDDEN` for every failure. The receipt link is the buyer's backup in `PAID` and `DISPATCHED`. |
| Restrict CORS to the frontend origin | `CorsConfig` unchanged. The limiter runs after `CorsFilter`, so 429 responses carry the right headers. |
| Secrets in environment variables, `.env.example` names only | New variables listed by name. `INITIAL_ADMIN_PASSWORD` is `sync: false` in `render.yaml`. |
| Never log passwords, hashes, JWTs, tokens, PINs | No new log statement takes those values. Log capture test extended. The seeder logs variable names only. |
| Treat all text as untrusted | New DTOs return stored text. Frontend renders text only (frontend rule). |

### Explicit non-goals

- No password reset, refresh tokens, email verification or JWT revocation.
- No admin product or user management, and no product delete endpoint.
- No one-time code or admin-assisted reset for recovery (future options, Requirement 17 note). Recovery is refused in `PAID` and `DISPATCHED`.
- No rate limiting beyond the four path groups and the `LoginThrottle`, and no distributed limiter.
- No conversion between `0803...` and `+234803...`.
- No image upload endpoint, no server-side Cloudinary calls, no check that the image exists.
- No change to the escrow state machine, ledger, payment, release or admin payout logic.
- No notifications and no exposure of the seller's phone to buyers.
- No analytics, offers, charts or storefront grids.

## Implementation Order

Order chosen so pure classes (and their property tests) come first, then the schema, then services, then web wiring, then the changes to existing responses, then the slow integration tests.

1. **Pure classes with property tests:** `PhoneNormalizer` (and the `OrderService.normalizePhone` delegate), `EmailNormalizer`, `StrictJson`, `PasswordRules`, `CloudinaryImageUrlValidator`, `ProductInputValidator`, `InitialAdminSeedPlan`, `TokenBucket`, `BoundedStore`, `BucketStore`, `LoginIdentifierKey`, `LoginThrottle` (fake-clock tests), rule matching in `RateLimitService`, `JwtIssuer.parseTtl`. Properties 1, 2, 3, 4, 7, 8, 9, 10, 11, 16, 17, 18, and the store and clock parts of 22.
2. **Migration and entities:** `V2__mvp_auth_catalog.sql`, `Seller` and `Product` and `Order` changes, repository finders, `ErrorCode` and `ApiException` additions. Migration integration test.
3. **Configuration:** `CloudinaryProperties`, `RateLimitProperties`, TTL properties, `application.properties`, `.env.example`, `render.yaml`, `AbstractPostgresIT` additions, startup validation test.
4. **Services:** `PasswordConfig`, `JwtIssuer`, `SellerAccountService`, `AuthService`, `InitialAdminSeeder`, `SellerProfileService`, `SellerProductService`, `SellerOrderQueryRepository` and service, `DashboardQueryRepository` and service, `RecoverTokenService`, `RateLimitedException` (and the `GlobalExceptionHandler` method), and `AuthService` wired to `LoginThrottle`. Properties 5, 6, 12, 13, 14, 15, 19, 22.
5. **Controllers and security:** `AuthController`, `SellerProfileController`, `SellerProductController`, `SellerOrderQueryController`, `SellerDashboardController`, `OrderTokenRecoveryController`, `SecurityConfig` (public auth path, rate-limit filter), `RateLimitFilter` and the scheduled cleanup.
6. **Enrichments:** `PublicProductView`, `ProductRepository.findPublicById`, `ProductService`, `OrderView`, `ProductStoreLookup`, `OrderViewService`. Properties 20 and 21.
7. **Integration tests:** register and login, seeder, products and cap concurrency, profile, seller orders and dashboard, enrichment, `RateLimitIT` (per-IP 60 per minute boundary), `LoginThrottleIT` (429 after 10 failures), recovery (three allowed and seven blocked states), log capture extension. Then the full regression run (all 193 existing tests).
8. **After the first deploy:** the client IP check in section 11.

### New files

| Area | Files |
|---|---|
| `common` | `PhoneNormalizer`, `EmailNormalizer`, `StrictJson`, `PasswordConfig`, `ratelimit/RateLimitFilter`, `RateLimitService`, `RateLimitRule`, `RateLimitProperties`, `TokenBucket`, `BoundedStore`, `BucketStore`, `LoginThrottle`, `LoginIdentifierKey`, `RateLimitedException` |
| `auth` | `controller/AuthController`, `service/AuthService`, `JwtIssuer`, `InitialAdminSeeder`, `InitialAdminSeedPlan`, `PasswordRules`, `dto/SellerAuthResponse`, `AdminAuthResponse`, `AdminProfile` |
| `seller` | `controller/SellerProfileController`, `SellerDashboardController`, `service/SellerAccountService`, `SellerProfileService`, `DashboardService`, `repository/DashboardQueryRepository`, `dto/SellerProfile`, `DashboardSummary`, `ProfileUpdate`, `BankDetails` |
| `product` | `controller/SellerProductController`, `service/SellerProductService`, `ProductInputValidator`, `CloudinaryImageUrlValidator`, `CloudinaryProperties`, `dto/SellerProductView`, `ValidatedProduct` |
| `order` | `controller/SellerOrderQueryController`, `OrderTokenRecoveryController`, `service/SellerOrderQueryService`, `RecoverTokenService`, `ProductStoreLookup`, `JpaProductStoreLookup`, `repository/SellerOrderQueryRepository`, `dto/SellerOrderSummary`, `SellerOrderDetail`, `RecoverTokenResponse`, `ProductStoreInfo` |
| `resources` | `db/migration/V2__mvp_auth_catalog.sql` |
| `test` | `SharedPostgres`, property tests for Properties 1 to 22 (including `LoginThrottlePropertyTest`), `RateLimitIT`, `LoginThrottleIT`, `RegisterLoginIT`, `InitialAdminSeederIT`, `SellerProductIT`, `SellerProfileIT`, `SellerOrderDashboardIT`, `TokenRecoveryIT`, `MigrationV2IT`, `AuthCatalogStartupValidationTest`, `RenderYamlTest` |

### Modified files

| File | Change |
|---|---|
| `common/SecurityConfig` | public `/api/v1/auth/**`, optional `RateLimitFilter` after `CorsFilter` |
| `common/ErrorCode`, `common/ApiException` | `PRODUCT_LIMIT_EXCEEDED` (422), `RATE_LIMITED` (429) and their messages |
| `common/GlobalExceptionHandler` | one handler for `RateLimitedException` that adds `Retry-After` |
| `order/service/OrderService` | `normalizePhone` delegates to `PhoneNormalizer` |
| `order/service/OrderViewService`, `order/dto/OrderView` | three appended components, extra constructor |
| `order/entity/Order` | `replaceAccessTokenHash` |
| `product/dto/PublicProductView`, `product/service/ProductService`, `product/repository/ProductRepository`, `product/entity/Product` | store name, joined query, finders, extra constructor |
| `seller/entity/Seller`, `seller/repository/SellerRepository`, `auth/repository/AdminRepository` | new fields and finders |
| `application.properties`, `.env.example`, `backend/render.yaml` | new settings (section "Configuration and environment variables") |
| `AbstractPostgresIT`, `SensitiveLogCaptureTest` | test configuration and log capture additions |

## Risks and Open Points

1. **Login lockout trade-off (Assumption 19).** The `LoginThrottle` is per identifier, not per IP. Anyone who knows a merchant's email or WhatsApp number can send 10 wrong passwords and lock that merchant out of login for up to 15 minutes, and can repeat it. The throttle is a brake on password guessing, not a security boundary against a determined attacker. Accepted for the beta because the per-IP limit alone would not slow a slow guessing attack on one account. Related limits: an attacker who sends many distinct identifiers creates one entry each, bounded by the 10,000-entry cap and the 60 per minute per-IP limit, and when the cap is full of live entries all logins get 429 until entries expire (16.26). Garbage phone values share one `invalid-identifier` entry to limit this. The throttle state is per instance and resets on restart or when the free instance sleeps.
2. **Recovery residual risk (Requirement 17, founder sign-off).** Recovery is allowed only in `CREATED`, `DELIVERED` and `DISPUTED` and refused in the other seven states, so a seller who knows the buyer's phone and the order id cannot recover the token while the PIN is shown (`PAID`, `DISPATCHED`). Accepted limitation: a buyer who loses the token while the order is `PAID` or `DISPATCHED` can only get back in with the saved receipt link `/orders/{id}#t=<token>`, so the frontend must push "Save your receipt link" at checkout and on the order page. Future options: a one-time code sent to the phone, or an admin-assisted reset. Remaining mitigations: per-order (5 per hour) and per-IP (20 per hour) limits, token rotation, and the audit row. An attacker can also burn the per-order limit to stop the real buyer recovering for up to an hour; this is accepted for the beta.
3. **Client IP behind Render (verify after deploy).** The design relies on Tomcat's `RemoteIpValve` and the assumption that Render's proxy appends the real peer to `X-Forwarded-For` from an internal address. This was not verified against Render's documentation. The three-step check in section 11 must be run once (step (a) now means 61 requests in a minute from one network, or 11 wrong logins for the login throttle). If a CDN edge address is the only address seen, all users on that edge share a bucket (legitimate users get 429 too often). Nigerian mobile carriers put many users behind one address (carrier-grade NAT). The default per-IP limit on `/api/v1/auth/**` was therefore raised from 10 to 60 per minute, so a few merchants on one MTN, Airtel or Glo address can sign in together, and per-account guessing protection moved to the `LoginThrottle`. The limits are configuration if 60 proves too low or too high. IPv6 clients can rotate addresses inside their /64; the key is the full address in this version.
4. **In-memory limiter.** State is per instance and resets on restart and on every wake-up of the sleeping free instance, which gives an attacker a fresh budget after each sleep. Accepted for one instance (Assumption 15).
5. **Phone spelling duplicates.** `0803...` and `+234803...` are different values for uniqueness, login and recovery (Assumption 3). A merchant can register twice with two spellings, and a buyer must type the same spelling at recovery as at checkout.
6. **JWT in `localStorage` (frontend).** XSS is the main risk, covered by the frontend rules in `security.md`. There is no revocation, so a stolen seller token works until it expires (24 hours).
7. **Unsigned Cloudinary preset.** Anyone who learns the preset name can upload images to the cloud. The backend only checks that a URL points at this cloud, not that the seller made the upload, so orphan uploads can accumulate and use free-tier quota. The preset restrictions in `security.md` limit size and type. A periodic clean-up of unreferenced images is out of scope.
8. **BCrypt on the free instance.** Strength 10 takes roughly 100 ms on a normal core and can take about a second on a heavily shared one, so signup and login can feel slow, and BCrypt is the main CPU cost an attacker can trigger. The auth rate limit bounds it. The encoder strength is a single constant if it needs tuning.
9. **No password reset.** A merchant who forgets the password cannot recover the account in the beta (Out of Scope).
10. **Trigger in V2.** The `store_name` default trigger exists only to keep seven existing integration test classes working. It can be dropped by a later migration once those tests set `store_name` themselves.
11. **Mapping of unique violations.** The constraint-name map covers V1's `sellers_email_key` and V2's two indexes. A future new unique constraint on `sellers` must be added to `toConflict`, otherwise it surfaces as `INTERNAL_ERROR`. A unit test lists the current names.
12. **Lenient UUID parsing.** `UUID.fromString` accepts non-canonical forms. The limiter canonicalises the order id. Existing endpoints that parse ids this way are not changed here.
