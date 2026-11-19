# Implementation Plan: MVP Auth and Catalog

## Overview

This plan implements `requirements.md` and `design.md` in this folder, on top of the escrow core in `backend/kiosq` (Java 21, Spring Boot 3.5.x). It follows the design's Implementation Order: pure classes with property tests first, then configuration, error types, the Flyway V2 migration, entities and repositories, then services and controllers one feature at a time, then the Testcontainers integration tests, then deployment and configuration hygiene. This spec is backend only. It has no frontend implementation tasks.

Conventions for every task:
- Package by feature under `com.kiosq`, with the file lists from the design's "New files" and "Modified files" tables. Paths below are relative to `backend/kiosq/src/main/java/com/kiosq/` for main code and `backend/kiosq/src/test/java/com/kiosq/` for tests, unless a full path is given.
- Money is `long` kobo. No `float` or `double` on any money path. Kobo request fields are read as `JsonNode` and accepted only when `isIntegralNumber()`.
- `backend/kiosq/src/main/resources/db/migration/V1__order_lifecycle_escrow.sql` is never edited. All schema changes are in `V2__mvp_auth_catalog.sql`.
- Never log or return passwords, password hashes, JWTs, order tokens, delivery PINs or phone numbers from recovery. Seller and public types never carry the PIN. Public and buyer types never carry the floor price.
- The 193 existing tests must pass after every group, with none removed or disabled. Run `./mvnw test` in `backend/kiosq` (Docker is available, so every `*IT` class runs against Testcontainers PostgreSQL). Tests that need care:
  - Seven existing ITs insert sellers with raw SQL that has no `store_name`. They keep working only because V2 adds the `sellers_default_store_name` trigger. Do not edit them.
  - `ResponseFormatPropertyTest` builds `OrderView` and `PublicProductView` directly. Keep the old constructors.
  - `TokenServiceTest` calls `OrderService.normalizePhone`. Keep it as a one-line delegate to `PhoneNormalizer`.
  - `SensitiveLogCaptureTest` and `PinSecrecyPropertyTest` construct `OrderViewService` with four arguments. Keep that constructor.
  - `AdminIdentityRoleResolutionPropertyTest` imports `SecurityConfig` with no rate limiter bean. Take the limiter as `ObjectProvider<RateLimitService>`.
  - `EnvExampleTest` requires every `${VAR` in `application.properties` to be listed by name only in `.env.example`.
  - `ProdStartupValidationTest` and `CorsPolicyTest` must keep passing unchanged.
  - `AbstractPostgresIT` only gains additions. High rate limits go in an inline `@TestPropertySource`, never in `DynamicPropertySource`, so a subclass can lower them.
- Property tests use jqwik 1.9.2. Each property is its own `@Property` method, tagged with a comment like `// Feature: 02-mvp-auth-catalog, Property N: <title>`, using the `tries` counts in design.md (500 for Properties 3, 8, 9, 10, 11, 15 and 16; 200 for Properties 12, 13, 14, 17, 19 and 22; at least 100 for the rest). Oracles are written independently of production code. Tests never use the network.
- Property test sub-tasks are marked optional with `*`. The unit and integration test sub-tasks are not optional, because they cover authentication, token recovery and the rate limits, which guard money. Run every property task before real money is used.

## Tasks

- [ ] 1. Pure account and product helpers
  - [ ] 1.1 Create `PhoneNormalizer`, `EmailNormalizer`, `StrictJson` and `PasswordRules`
    - Create `common/PhoneNormalizer`, `common/EmailNormalizer`, `common/StrictJson` and `auth/service/PasswordRules`
    - Phone rule: remove spaces and dashes, accept only `^(\+234|234|0)[789][01]\d{8}$`, else null. Email rule: trim, lowercase with `Locale.ROOT`, shape check, 1 to 254 characters. Password rule: at least 8 characters and at most 72 UTF-8 bytes, never trimmed
    - `StrictJson` exposes `absent`, `text` (textual nodes only, no coercion), `integer` (`isIntegralNumber()` and `canConvertToLong()`) and `bool`
    - Modify `order/service/OrderService`: `normalizePhone` becomes a one-line delegate to `PhoneNormalizer.normalize`, so `TokenServiceTest` is unchanged
    - _Requirements: 1.3, 1.4, 1.5, 2.1, 6.4, 6.6, 13.3, 17.2_

  - [ ]* 1.2 Write property test for phone normalisation
    - **Property 1: Phone normalisation matches the legacy rule and is idempotent**
    - Generators mix the three prefix forms, spaces, dashes, letters, newlines, Unicode digits and over-long strings. Compare with the old rule written independently in the test
    - **Validates: Requirements 1.4, 2.1, 5.2, 17.2, 13.7**

  - [ ]* 1.3 Write property test for email normalisation
    - **Property 2: Email normalisation is trim, lowercase, shape check and idempotent**
    - **Validates: Requirements 1.3, 2.1**

  - [ ] 1.4 Create `CloudinaryImageUrlValidator`
    - Create `product/service/CloudinaryImageUrlValidator` (pure, built from the cloud name). Accept only `https`, exact host `res.cloudinary.com` (whole raw authority, case-insensitive), no fragment, path `/<cloudName>/image/upload/` plus at least one non-empty segment, no segment that percent-decodes to `..`, no backslash raw or decoded, at most 2,048 characters. A query string is allowed
    - _Requirements: 6.3, 6.9_

  - [ ]* 1.5 Write property test for Cloudinary URL validation
    - **Property 11: Cloudinary URL validation**
    - Build valid URLs from parts. Mutations: another cloud name, prefix or different-case cloud name, `res.cloudinary.com.evil.com`, userinfo, explicit port, trailing-dot host, `http`, fragment, `..`, `%2e%2e`, `.%2E`, backslash, `%5C`, missing segment, over 2,048 characters. 500 tries
    - **Validates: Requirements 6.3, 14.8**

  - [ ] 1.6 Create `ProductInputValidator` and `ValidatedProduct`
    - Create `product/service/ProductInputValidator` and `product/dto/ValidatedProduct`
    - Field order: `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, `active` (only when `allowActive`). Lengths counted in code points, name stripped, absent description becomes empty, absent floor defaults to the asking price, asking price `0 < p <= maxOrderKobo`, floor `0 < f <= asking`. Messages carry the `products[i].` prefix for batch items. `id`, `sellerId` and `createdAt` are never read
    - _Requirements: 6.1, 6.2, 6.4, 6.5, 6.6, 6.7, 6.8, 7.5, 8.4_

  - [ ]* 1.7 Write property test for product input validation
    - **Property 8: Product input validation accepts exactly the valid inputs**
    - Compare with an independent oracle, check the first-failing-field order and the batch prefix. 500 tries
    - **Validates: Requirements 6.1, 6.2, 6.7, 7.5, 8.4, 14.1**

  - [ ]* 1.8 Write property test for kobo field strictness
    - **Property 9: Kobo fields accept only JSON integers in range**
    - Values: integers, `100.0`, `1e3`, strings, booleans, null, arrays, numbers above `Long.MAX_VALUE`, zero, negatives. 500 tries
    - **Validates: Requirements 6.4, 6.6, 13.3, 14.1**

- [ ] 2. Pure rate-limit and seed classes
  - [ ] 2.1 Create `TokenBucket`, `BoundedStore` and `BucketStore`
    - Create `common/ratelimit/TokenBucket`, `BoundedStore`, `BucketStore`, `RateLimitRule` and the `Expirable` contract
    - Integer arithmetic only (token-nanoseconds), lazy refill, `synchronized` per bucket, injectable `LongSupplier` clock, `Retry-After` of at least 1 whole second. Store cap 10,000, idle eviction 1 hour, evict full or idle buckets oldest-last-access first, retire-then-remove, `STORE_FULL` when nothing can be evicted
    - _Requirements: 16.1, 16.8, 16.13, 16.14, 16.15_

  - [ ]* 2.2 Write property test for the token bucket
    - **Property 16: Token bucket never over-admits and reports the right wait**
    - Fake clock, capacity 1 to 1,000, periods 1 second to 24 hours, 2 to 64 concurrent threads at one instant. 500 tries
    - **Validates: Requirements 16.1, 16.8, 16.15, 14.9**

  - [ ]* 2.3 Write property test for the bucket store bounds
    - **Property 17: Bucket store is bounded and eviction loses nothing**
    - Up to 25,000 key and time events with a small cap. 200 tries
    - **Validates: Requirements 16.13, 16.14**

  - [ ] 2.4 Create `LoginThrottle` and `LoginIdentifierKey`
    - Create `common/ratelimit/LoginThrottle` and `LoginIdentifierKey`
    - `reserve` is atomic and runs before any password comparison, `clear` after a success, `refund` after a non-401 failure. Map key is SHA-256 hex of realm and key. Same `BoundedStore` bounds. Defaults 10 failures per 15 minutes. Separate SELLER and ADMIN realms. Invalid phones share the fixed key `invalid-identifier`. Logs nothing about identifiers
    - _Requirements: 2.14, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23, 16.24, 16.25, 16.26_

  - [ ] 2.5 Create `InitialAdminSeedPlan`
    - Create `auth/service/InitialAdminSeedPlan` (pure `decide(email, password)` returning `SEED`, `SKIP_UNSET`, `WARN_PARTIAL` or `WARN_INVALID` with variable names only)
    - _Requirements: 3.4, 3.5, 3.6, 3.7_

  - [ ]* 2.6 Write property test for the seed decision
    - **Property 7: Initial admin seed decision**
    - **Validates: Requirements 3.4, 3.5, 3.6, 3.7**

- [ ] 3. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 4. Configuration and test base
  - [ ] 4.1 Add application settings and `.env.example` names
    - Modify `backend/kiosq/src/main/resources/application.properties`: `kiosq.security.jwt-seller-ttl=${JWT_SELLER_TTL:PT24H}`, `kiosq.security.jwt-admin-ttl=${JWT_ADMIN_TTL:PT8H}`, `kiosq.cloudinary.cloud-name=${CLOUDINARY_CLOUD_NAME:}`, `kiosq.admin.initial-email=${INITIAL_ADMIN_EMAIL:}`, `kiosq.admin.initial-password=${INITIAL_ADMIN_PASSWORD:}`, `server.forward-headers-strategy=native`, and the plain `kiosq.ratelimit.*` keys with the design defaults
    - Modify `backend/kiosq/.env.example`: add `JWT_SELLER_TTL`, `JWT_ADMIN_TTL`, `CLOUDINARY_CLOUD_NAME`, `INITIAL_ADMIN_EMAIL` and `INITIAL_ADMIN_PASSWORD` by name only, plus a comment that rate limits are overridden with `KIOSQ_RATELIMIT_*`
    - Do not add a Cloudinary default to `application-local.properties`
    - _Requirements: 2.7, 3.8, 6.9, 16.7, 16.12, 16.17_

  - [ ] 4.2 Create `CloudinaryProperties` and `RateLimitProperties`
    - Create `product/service/CloudinaryProperties` (startup fails in every profile when blank or not matching `^[A-Za-z0-9_-]+$`, message names `CLOUDINARY_CLOUD_NAME`, never the value) and `common/ratelimit/RateLimitProperties` (`@Validated`, every capacity and period positive, no overflow of `capacity * period`, `idle-eviction` at least the longest period and the login window, failure names the property)
    - _Requirements: 6.9, 16.7, 16.13, 16.18_

  - [ ] 4.3 Extend `AbstractPostgresIT` and add `SharedPostgres`
    - Create test class `SharedPostgres` (container start moved out of the static block so jqwik SQL properties can reuse it, runs Flyway once). Modify `AbstractPostgresIT` to use it
    - `DynamicPropertySource` adds `kiosq.cloudinary.cloud-name=kiosq-test`. Add an inline `@TestPropertySource` with very high capacities for every rate rule and `kiosq.ratelimit.login-failures.max=100000`. Do not put limits in `DynamicPropertySource`
    - Existing tests that extend it must still pass
    - _Requirements: 14.12, 16.17_

  - [ ] 4.4 Write startup validation tests and check `EnvExampleTest`
    - Create test `AuthCatalogStartupValidationTest` (`ApplicationContextRunner`, in the style of `ProdStartupValidationTest`): missing or invalid `CLOUDINARY_CLOUD_NAME`, bad `JWT_SELLER_TTL` and `JWT_ADMIN_TTL` (zero, negative, not ISO-8601), non-positive rate-limit settings. Each failure names the variable or property and never echoes the value
    - Confirm `EnvExampleTest` and `ProdStartupValidationTest` pass unchanged
    - _Requirements: 2.8, 3.8, 6.9, 16.7_

- [ ] 5. Error codes and exception handling
  - [ ] 5.1 Add `PRODUCT_LIMIT_EXCEEDED`, `RATE_LIMITED` and `RateLimitedException`
    - Modify `common/ErrorCode` (`PRODUCT_LIMIT_EXCEEDED` 422, `RATE_LIMITED` 429) and `common/ApiException` (exhaustive `defaultMessage` switch gets both messages)
    - Create `common/ratelimit/RateLimitedException` (extends `ApiException`, carries `retryAfterSeconds`)
    - Modify `common/GlobalExceptionHandler`: one `@ExceptionHandler(RateLimitedException.class)` returning 429 with `{ code, message }` and `Retry-After` of at least 1. `handleApi` is unchanged
    - _Requirements: 13.1, 16.8, 2.14, 7.6_

  - [ ] 5.2 Write unit tests for the new error types
    - Test `RateLimitedException` response status, body shape (only `code` and `message`) and `Retry-After`. Test that existing codes still map to the same status and message
    - _Requirements: 13.1, 13.7_

- [ ] 6. Flyway V2 migration
  - [ ] 6.1 Write `V2__mvp_auth_catalog.sql`
    - Create `backend/kiosq/src/main/resources/db/migration/V2__mvp_auth_catalog.sql` exactly as in design.md: add `store_name` and `whatsapp_phone`, backfill `store_name` from `display_name`, then `SET NOT NULL`, the two CHECK constraints, the `sellers_default_store_name` trigger and function, `uq_sellers_email_lower`, `uq_sellers_whatsapp_phone` (partial, ignores nulls), `idx_orders_seller_state`, `idx_orders_seller_created`, `idx_products_seller_created`
    - Do not edit V1. Leave `seller_bank_all_or_none` as it is
    - _Requirements: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8_

  - [ ] 6.2 Write the V2 migration integration test
    - Create test `MigrationV2IT`: migrate to V1, insert sellers, migrate to V2, then check backfill, null phones, NOT NULL, V1 checksum unchanged, length and phone CHECKs, two null phones allowed and two equal phones rejected, emails differing by case rejected, the three indexes in `pg_indexes`, partial bank details still rejected, a legacy insert without `store_name` gets `display_name`, and a forced failure leaves `sellers` without the new columns
    - Run the full suite to confirm the seven raw-SQL seller ITs still pass
    - _Requirements: 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7, 4.8, 13.7, 14.5, 14.11_

- [ ] 7. Entities and repositories
  - [ ] 7.1 Extend `Seller`, `Product` and `Order`
    - Modify `seller/entity/Seller`: `storeName`, `whatsappPhone`, a new constructor, `updateProfile(...)`, getters. Keep the existing 4-argument constructor (sets `storeName = displayName`)
    - Modify `product/entity/Product`: extra constructor taking `createdAt`
    - Modify `order/entity/Order`: `replaceAccessTokenHash(String)` (64-character lowercase hex only, touches nothing else)
    - _Requirements: 4.2, 5.1, 7.2, 17.7, 17.12_

  - [ ] 7.2 Add repository finders
    - Modify `seller/repository/SellerRepository` (`findByEmailLower`, `findByWhatsappPhone`, `findByIdForUpdate` with `PESSIMISTIC_WRITE`), `auth/repository/AdminRepository` (`findByEmailLower`) and `product/repository/ProductRepository` (`countBySellerId`, `findByIdAndSellerId`, `findBySellerIdOrderByCreatedAtDescIdDesc`)
    - Run `./mvnw test` and confirm all 193 existing tests still pass
    - _Requirements: 1.7, 1.8, 2.1, 2.2, 7.7, 8.5_

- [ ] 8. JWT issuing and password hashing
  - [ ] 8.1 Create `JwtIssuer` and `PasswordConfig`
    - Create `auth/service/JwtIssuer` (same HMAC key construction as `JwtAuthFilter`, claims `sub` and `role`, TTLs from `JWT_SELLER_TTL` and `JWT_ADMIN_TTL`, `parseTtl` fails startup naming the variable without echoing the value) and `common/PasswordConfig` (`BCryptPasswordEncoder(10)`)
    - Do not change `JwtAuthFilter` or `PrincipalResolver`
    - _Requirements: 2.7, 2.8, 2.9, 13.5, 1.6_

  - [ ]* 8.2 Write property test for JWT issuing
    - **Property 6: Issued JWTs are accepted by the existing filter with the right role only**
    - Cover role and TTL claims, acceptance by `JwtAuthFilter`, 403 for a SELLER token on an admin path and the reverse, 401 for an expired token, and `parseTtl` accepting only positive ISO-8601 durations
    - **Validates: Requirements 2.7, 2.8, 2.9, 13.5**

- [ ] 9. Registration, login and the auth endpoints
  - [ ] 9.1 Create `SellerAccountService`
    - Create `seller/service/SellerAccountService` with `create` and `updateProfile` inside a `TransactionTemplate` using `saveAndFlush`. Catch `DataIntegrityViolationException` outside the transaction and map by constraint name (`sellers_email_key` and `uq_sellers_email_lower` to `email`, `uq_sellers_whatsapp_phone` to `whatsappPhone`, anything else rethrown as `INTERNAL_ERROR`)
    - _Requirements: 1.7, 1.8, 1.9, 4.5, 5.6_

  - [ ] 9.2 Write unit tests for the conflict mapping
    - Test `toConflict` for each current constraint name and an unknown name, and list the current names so a future constraint must be added
    - _Requirements: 1.7, 1.8, 1.9_

  - [ ] 9.3 Create `AuthService` and the auth DTOs
    - Create `auth/service/AuthService`, `auth/dto/SellerAuthResponse`, `AdminAuthResponse`, `AdminProfile`, and `seller/dto/SellerProfile`
    - Register: validate in order `fullName`, `storeName`, `email`, `whatsappPhone`, `password`; ignore `id`, `role`, `createdAt` and bank fields; BCrypt hash; 201 with token and profile. Login (seller and admin): validate (400 consumes nothing), build `LoginIdentifierKey`, `reserve` before any lookup, one BCrypt comparison against the real hash or the dummy hash, identical 401, `clear` on success, `refund` on non-401 failures, `RateLimitedException` when denied. Passwords over 72 bytes count as a mismatch. Never log passwords, hashes or JWTs
    - `SellerProfile` has no `NON_NULL` (bank fields are `null`) and no password hash component
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.10, 1.11, 1.12, 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.10, 2.12, 2.13, 2.14_

  - [ ] 9.4 Create `AuthController` and make `/api/v1/auth/**` public
    - Create `auth/controller/AuthController` (`POST /api/v1/auth/register` 201, `/login`, `/admin/login`, bodies read as `JsonNode`)
    - Modify `common/SecurityConfig`: `requestMatchers("/api/v1/auth/**").permitAll()`. Every other rule stays unchanged
    - _Requirements: 1.1, 1.12, 2.1, 2.2, 2.11, 13.2, 13.10_

  - [ ]* 9.5 Write property test for account field validation
    - **Property 3: Account field validation accepts exactly the valid values and names the first invalid field**
    - Include multi-byte passwords (36 two-byte characters pass, 37 fail, 7 four-byte characters fail on length), unchanged stored password, and mixed JSON types. 500 tries
    - **Validates: Requirements 1.2, 1.5, 5.2, 5.12, 1.12, 14.14**

  - [ ]* 9.6 Write property test for login failure behaviour
    - **Property 5: Login failures are indistinguishable and always do one BCrypt comparison**
    - Spy `PasswordEncoder`: exactly one `matches` call for unknown account, wrong password and over-72-byte password. Zero calls and zero lookups for invalid credentials
    - **Validates: Requirements 2.3, 2.4, 2.5, 2.12, 2.13**

  - [ ]* 9.7 Write property test for the login throttle
    - **Property 22: Login throttle**
    - Drive `AuthService` with a fake clock and a spy encoder: at most 10 evaluated attempts per key per window (also under 2 to 64 concurrent threads), the 11th returns `RATE_LIMITED` with a correct `Retry-After` and zero `matches` calls even with the right password, success clears, 400 consumes nothing, unknown accounts count like known ones, an exception after reserve refunds, realms are separate, store bounds hold. 200 tries
    - **Validates: Requirements 2.14, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23, 16.24, 16.25, 16.26, 14.13**

  - [ ] 9.8 Write register and login integration tests
    - Create test `RegisterLoginIT`: register then login by email, register then login by phone, duplicate email differing only in letter case, duplicate phone, 8 concurrent identical registrations (exactly one 201, the rest 409, no 500), admin login, seller credential on admin login and the reverse, stored hash starts with `$2`, extra body fields ignored, invalid body and wrong content type give 400
    - _Requirements: 1.1, 1.7, 1.8, 1.9, 1.11, 1.12, 2.1, 2.2, 2.3, 2.6, 14.5_

- [ ] 10. Initial admin seeder
  - [ ] 10.1 Create `InitialAdminSeeder`
    - Create `auth/service/InitialAdminSeeder` (`ApplicationRunner`): decide with `InitialAdminSeedPlan`, then one transaction with `pg_advisory_xact_lock`, count `admins`, insert with `ON CONFLICT (email) DO NOTHING`. INFO and WARN lines name variables only and never include the password or its hash. A database error is one WARN and startup continues
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7_

  - [ ] 10.2 Write seeder integration tests
    - Create test `InitialAdminSeederIT`: seeds when empty, skips when an admin exists (no WARN), skips when both unset, WARN when only one is set, WARN when invalid, two seeder instances on two threads leave one row (including different emails), log capture shows no password or hash
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 14.5_

- [ ] 11. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 12. Seller profile
  - [ ] 12.1 Create the seller profile endpoints
    - Create `seller/controller/SellerProfileController` (`GET` and `PUT /api/v1/seller/profile`), `seller/service/SellerProfileService`, `seller/dto/ProfileUpdate`, `seller/dto/BankDetails`
    - Validate `fullName`, `storeName`, `whatsappPhone` with the registration rules, then bank details all or none (`accountNumber` exactly 10 digits, other fields 1 to 100 characters after trimming). All absent clears the stored details. Ignore `email`, `password`, `id` and `createdAt`. Seller id only from the JWT `sub`. Validation runs before any write
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.9, 5.10, 5.11, 5.12_

  - [ ]* 12.2 Write property test for bank details
    - **Property 4: Bank details are all or none and well formed**
    - **Validates: Requirements 5.3, 5.4, 5.5, 5.12**

  - [ ] 12.3 Write profile integration tests
    - Create test `SellerProfileIT`: GET with null bank fields, PUT with all bank fields, PUT clearing them, partial bank fields (400, seller unchanged), duplicate phone (409), extra fields ignored, 401 without a token, 403 with an admin token
    - _Requirements: 5.1, 5.2, 5.4, 5.5, 5.6, 5.7, 5.11_

- [ ] 13. Seller products
  - [ ] 13.1 Create `SellerProductService` and product DTOs
    - Create `product/service/SellerProductService` and `product/dto/SellerProductView`
    - `createAll` takes `findByIdForUpdate` on the seller row, counts all products (active and inactive), rejects with `PRODUCT_LIMIT_EXCEEDED` above 20 in total, saves with `created_at = base + i microseconds`, all in one transaction. `update` uses `findByIdAndSellerId`, leaves `active` unchanged when omitted, and resets the floor to the asking price when omitted. `list` is newest first with `id` descending ties. No delete method
    - _Requirements: 7.1, 7.2, 7.6, 7.7, 7.8, 7.9, 8.1, 8.2, 8.3, 8.5, 8.6, 8.7_

  - [ ] 13.2 Create `SellerProductController`
    - Create `product/controller/SellerProductController`: `POST /api/v1/seller/products` (201), `POST /api/v1/seller/products/batch` (201, body `{ "products": [1..20] }`, items validated in order before any database call, errors name `products[i].field`), `PUT /api/v1/seller/products/{id}` (id parsed manually, malformed id gives `NOT_FOUND`), `GET /api/v1/seller/products`. Seller id only from `SellerPrincipal`
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.10, 8.1, 8.3, 8.4, 8.5, 8.9, 6.8_

  - [ ]* 13.3 Write property test for batch creation
    - **Property 12: Batch creation is all or nothing and respects the cap**
    - Existing count 0 to 20, batches of 0 to 25 items with invalid items placed at random, a forced failure while saving item `k`. 200 tries
    - **Validates: Requirements 7.2, 7.4, 7.5, 7.6, 7.8, 14.2**

  - [ ]* 13.4 Write property test for seller isolation
    - **Property 13: Sellers cannot see or change each other's products**
    - The response for another seller's product equals the response for a nonexistent and a malformed id. 200 tries
    - **Validates: Requirements 5.8, 8.3, 8.5, 14.3**

  - [ ]* 13.5 Write property test for floor price default and update semantics
    - **Property 10: Floor price default and update semantics**
    - **Validates: Requirements 6.5, 6.8, 8.2**

  - [ ] 13.6 Write product integration tests
    - Create test `SellerProductIT`: single create, batch of 20, batch of 21 (400), batch whose 4th item is invalid (400 naming `products[3]...`, count unchanged), exact cap boundary at 20, concurrent creates at the cap (count never above 20), update, hide with `active:false` then public 404 and existing orders unaffected, list ordering, other seller gets 404, 401 and 403 cases, a floor price never in any public response
    - _Requirements: 7.1, 7.2, 7.5, 7.6, 7.7, 7.8, 7.10, 8.1, 8.3, 8.8, 8.9, 14.5_

- [ ] 14. Seller order list, detail and dashboard
  - [ ] 14.1 Create the seller order queries
    - Create `order/repository/SellerOrderQueryRepository` (`JdbcTemplate`, the exact SQL in design.md, one `VISIBLE_STATES` constant), `order/service/SellerOrderQueryService` (parses the id itself, identical `NOT_FOUND` for malformed, missing, other seller's and unpaid), `order/dto/SellerOrderSummary`, `order/dto/SellerOrderDetail` (both `NON_NULL`)
    - Never select `pin_*`, `access_token_hash`, `payment_reference`, `checkout_link`, fee columns or the floor price. `payoutKobo = item_price_kobo - seller_fee_kobo` as `long`
    - _Requirements: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.8, 10.1, 10.2, 10.3, 10.4, 10.5, 10.6, 10.7, 10.8_

  - [ ] 14.2 Create `SellerOrderQueryController`
    - Create `order/controller/SellerOrderQueryController` with `GET /api/v1/seller/orders` and `GET /api/v1/seller/orders/{id}`. Do not modify the existing `SellerOrderController`
    - _Requirements: 9.1, 9.7, 10.1, 10.9, 13.2_

  - [ ]* 14.3 Write property test for seller order queries
    - **Property 14: Seller order queries equal an independent oracle**
    - Uses `SharedPostgres`, generated orders for two sellers in all ten states (up to 150), ties in `created_at`, list capped at 100. 200 tries
    - **Validates: Requirements 9.1, 9.2, 9.3, 9.4, 10.1, 10.2, 10.3, 10.4, 10.7, 10.8, 14.3**

  - [ ] 14.4 Create the dashboard
    - Create `seller/repository/DashboardQueryRepository` (one aggregate query with `FILTER`, `COALESCE`, cast to `BIGINT`), `seller/service/DashboardService`, `seller/dto/DashboardSummary` (exactly four `long` fields), `seller/controller/SellerDashboardController` (`GET /api/v1/seller/dashboard`)
    - _Requirements: 15.1, 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 15.8, 15.9, 15.10, 15.11, 15.12, 15.13, 15.14_

  - [ ]* 14.5 Write property test for the dashboard
    - **Property 15: Dashboard equals an independent oracle**
    - Oracle sums with `BigInteger` in Java. The other seller's orders never change the result. 500 tries with at most 40 orders per try
    - **Validates: Requirements 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 15.8, 15.9, 15.10, 14.7**

  - [ ] 14.6 Write seller order and dashboard integration tests
    - Create test `SellerOrderDashboardIT`: list and detail for each state, unpaid orders hidden, forbidden fields absent from the JSON, dashboard against seeded orders, the three V2 order indexes used for the seller queries, 401 without a token, 403 with an admin token on every new seller path
    - _Requirements: 9.1, 9.2, 9.6, 9.7, 10.3, 10.5, 15.1, 15.12, 4.8, 14.11_

- [ ] 15. Public product and buyer order view enrichment
  - [ ] 15.1 Enrich the public product view
    - Modify `product/dto/PublicProductView` (append `sellerStoreName` with `NON_NULL` on that component only, keep the 5-argument constructor), `product/repository/ProductRepository` (`findPublicById` joined query), `product/service/ProductService` (use it). `description: null` must still be written when it is null. `OrderService.create` keeps `findByIdAndActiveTrue`
    - _Requirements: 11.1, 11.2, 11.3_

  - [ ] 15.2 Enrich the buyer order view
    - Create `order/service/ProductStoreLookup`, `JpaProductStoreLookup`, `order/dto/ProductStoreInfo`. Modify `order/dto/OrderView` (append `productName`, `productImageUrl`, `sellerStoreName`, keep the old constructor) and `order/service/OrderViewService` (new `@Autowired` constructor, keep the 4-argument one). The lookup runs only after the token check. The PIN rule is unchanged
    - _Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6_

  - [ ]* 15.3 Write property test that responses never carry secrets
    - **Property 20: New response types never carry secrets**
    - Serialise every new or changed response type. Add the reflection scan of the `*.dto` packages for forbidden component names
    - **Validates: Requirements 1.10, 5.9, 9.6, 10.5, 10.6, 11.2, 12.4, 15.11, 14.4**

  - [ ]* 15.4 Write property test for serialisation conventions
    - **Property 21: Serialisation conventions**
    - **Validates: Requirements 9.5, 13.1, 13.4, 5.1**

  - [ ] 15.5 Write enrichment integration tests
    - Create test `EnrichmentIT`: public product has the old fields plus `sellerStoreName`, still has `"description": null`, no floor price, `PRODUCT_NOT_FOUND` carries no seller data. Order view has the three new fields and reflects a store rename, omits them when the lookup is empty, gives `FORBIDDEN` without them for a bad token. Run `ResponseFormatPropertyTest` and the existing order tests
    - _Requirements: 11.1, 11.2, 11.3, 12.1, 12.2, 12.3, 12.5, 12.6, 13.7_

- [ ] 16. Order token recovery
  - [ ] 16.1 Create `RecoverTokenService` and `OrderTokenRecoveryController`
    - Create `order/service/RecoverTokenService`, `order/controller/OrderTokenRecoveryController`, `order/dto/RecoverTokenResponse`
    - Controller checks the body is an object and `buyerPhone` normalises (else 400, no lookup). Service: row lock via `findByIdForUpdate` (skipped for a malformed id), constant-time phone compare always runs (dummy value when no order), state checked only afterwards, `RECOVERY_ALLOWED_STATES = {CREATED, DELIVERED, DISPUTED}`, one identical `FORBIDDEN` for every failure with no write, audit or rotation. On success rotate the hash with `TokenService.issue()` and write one `ORDER_TOKEN_RECOVERED` audit row (actor BUYER, details only `state`). No token, phone or PIN in logs, audit rows or errors
    - _Requirements: 17.1, 17.2, 17.3, 17.4, 17.5, 17.6, 17.7, 17.8, 17.9, 17.10, 17.11, 17.12, 17.14, 13.10_

  - [ ]* 16.2 Write property test for token recovery
    - **Property 19: Token recovery**
    - Fake repositories, all ten states, a spy on the phone comparison (exactly one per validated request), identical `FORBIDDEN` for the seven blocked states even with the correct phone, only the last of N recoveries valid. 200 tries
    - **Validates: Requirements 17.1, 17.3, 17.5, 17.6, 17.7, 17.8, 17.9, 17.11, 17.12, 14.10**

  - [ ] 16.3 Write token recovery integration tests
    - Create test `TokenRecoveryIT`: success with rotation in each of CREATED, DELIVERED and DISPUTED (old token rejected, new accepted, one `ORDER_TOKEN_RECOVERED` row, no PIN in the response); the identical 403 body in each of PAID, DISPATCHED, RELEASABLE, PAID_OUT, REFUNDED, EXPIRED and CANCELLED with the correct phone, no audit row and an unchanged hash; unknown order and wrong phone give the same 403; bad body gives 400; two concurrent recoveries leave the last committed token valid
    - _Requirements: 17.1, 17.3, 17.5, 17.7, 17.8, 17.10, 17.11, 14.11_

- [ ] 17. Rate limiter wiring
  - [ ] 17.1 Create `RateLimitService` and `RateLimitFilter`
    - Create `common/ratelimit/RateLimitService` (rules `auth`, `recover` with IP then order-id scopes, `deliver`, `webhook`, matched with `PathPatternParser`, order id canonicalised through `UUID.fromString`, throttled WARN log with rule id and hashed IP prefix only, scheduled cleanup every 10 minutes) and `common/ratelimit/RateLimitFilter` (never reads the body, writes the 429 JSON and `Retry-After` itself, uses `getRemoteAddr()` only). Create the small `ClientIp` helper
    - _Requirements: 16.1, 16.2, 16.3, 16.4, 16.5, 16.6, 16.8, 16.9, 16.10, 16.11, 16.12, 16.16_

  - [ ] 17.2 Wire the filter into `SecurityConfig`
    - Modify `common/SecurityConfig`: take `ObjectProvider<RateLimitService>` and add `RateLimitFilter` after `CorsFilter` and before `JwtAuthFilter` only when a limiter bean exists. Confirm `AdminIdentityRoleResolutionPropertyTest` and `CorsPolicyTest` still pass
    - _Requirements: 16.10, 13.9, 13.5_

  - [ ]* 17.3 Write property test for rule matching and keys
    - **Property 18: Rule matching and keys**
    - **Validates: Requirements 16.2, 16.3, 16.4, 16.5, 16.6, 16.11, 16.12**

  - [ ] 17.4 Write rate limit integration tests
    - Create test `RateLimitIT` with an inline `@TestPropertySource` that lowers only the limits it needs: 429 with `Retry-After` and `RATE_LIMITED` on each of the four path groups; the 60th request admitted and the 61st rejected on `/api/v1/auth/**` at the production default; recover-token per-order and per-IP limits; the 429 carries `Access-Control-Allow-Origin` for the allowed origin and none for another; a past-limit request with invalid JSON still gets 429; order creation and product endpoints never limited; a client `X-Forwarded-For` does not change the bucket
    - _Requirements: 16.2, 16.3, 16.5, 16.6, 16.8, 16.10, 16.11, 16.12, 16.17, 13.8, 13.9, 14.11_

  - [ ] 17.5 Write login throttle integration tests
    - Create test `LoginThrottleIT` with the production defaults: ten wrong passwords give ten 401, the 11th gives 429 with `Retry-After`, including with the correct password; a success before the tenth failure clears the count; unknown identifiers throttle the same way; a 400 between attempts does not count; admin and seller keys are independent; phone and email spellings of one normalised key share one allowance
    - _Requirements: 2.14, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23, 14.11_

- [ ] 18. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 19. Logging and regression
  - [ ] 19.1 Extend `SensitiveLogCaptureTest`
    - Modify `SensitiveLogCaptureTest` to cover register, login (good and bad), token recovery and a 429, asserting no password, hash, JWT, order token, PIN or recovery phone appears in the captured logs. Add the seeder run to the capture
    - Run the full `./mvnw test` and confirm the 193 original tests plus all new tests pass with none removed or disabled
    - _Requirements: 1.10, 2.10, 3.7, 13.6, 13.7, 13.11, 17.14_

- [ ] 20. Deployment and configuration hygiene
  - [ ] 20.1 Finalise `.env.example` and `render.yaml`
    - Modify `backend/kiosq/.env.example`: confirm `JWT_SELLER_TTL`, `JWT_ADMIN_TTL`, `CLOUDINARY_CLOUD_NAME`, `INITIAL_ADMIN_EMAIL`, `INITIAL_ADMIN_PASSWORD` are listed by name only, with no value
    - Modify `backend/render.yaml`: `INITIAL_ADMIN_EMAIL`, `INITIAL_ADMIN_PASSWORD` and `CLOUDINARY_CLOUD_NAME` with `sync: false`; `JWT_SELLER_TTL` (`PT24H`) and `JWT_ADMIN_TTL` (`PT8H`) with plain values
    - _Requirements: 3.8_

  - [ ] 20.2 Write the `render.yaml` test
    - Create test `RenderYamlTest` that reads `backend/render.yaml` and checks the three `sync: false` entries and the two TTL entries, and re-run `EnvExampleTest`
    - _Requirements: 3.8_

  - [ ] 20.3 Add the README note for local environment and the Render client IP check
    - Modify `README.md`: list the new local variables (`CLOUDINARY_CLOUD_NAME` required, `INITIAL_ADMIN_EMAIL` and `INITIAL_ADMIN_PASSWORD` optional, `JWT_SELLER_TTL`, `JWT_ADMIN_TTL`, `KIOSQ_RATELIMIT_*` overrides), and add a "After the first deploy" note: verify the client IP behind Render with the three checks in design.md section 11 (11 wrong logins from one network give 429 on the 11th; another network still logs in; a client `X-Forwarded-For` does not clear the 429). This is a manual step, not code
    - _Requirements: 16.12, 6.9_

- [ ] 21. Final checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Tasks marked with `*` are optional property tests. The unit and integration tests are not marked optional, because they cover authentication, token recovery and rate limits.
- Each task references specific requirements for traceability. Checkpoints ensure incremental validation.
- Pure classes (tasks 1.1, 2.1 and 2.5) have no Spring dependency and run in parallel in wave 0.
- Same-file edits are kept in different waves: `SecurityConfig` (9.4 then 17.2), `application.properties` and `.env.example` (4.1 then 20.1), `AbstractPostgresIT` (4.3 only).
- The frontend type file `frontend/kiosq/src/types/api.ts` is updated by the existing `.kiro/hooks/sync-api-types.json` hook when the new DTOs are saved. No task is needed here. This spec has no frontend tasks.
- Task 20.3 contains a manual post-deploy verification. It is documentation only.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "2.1", "2.5", "4.1"] },
    { "id": 1, "tasks": ["1.2", "1.3", "1.4", "2.2", "2.3", "2.4", "2.6", "4.2", "5.1", "6.1"] },
    { "id": 2, "tasks": ["1.5", "1.6", "4.3", "4.4", "5.2", "6.2", "7.1"] },
    { "id": 3, "tasks": ["1.7", "1.8", "7.2"] },
    { "id": 4, "tasks": ["8.1"] },
    { "id": 5, "tasks": ["8.2", "9.1", "10.1"] },
    { "id": 6, "tasks": ["9.2", "9.3", "10.2"] },
    { "id": 7, "tasks": ["9.4", "9.5", "9.6", "9.7"] },
    { "id": 8, "tasks": ["9.8", "12.1", "13.1", "14.1", "14.4", "15.1", "15.2", "16.1", "17.1"] },
    { "id": 9, "tasks": ["12.2", "12.3", "13.2", "14.2", "14.3", "14.5", "15.3", "15.4", "15.5", "16.2", "17.2", "17.3"] },
    { "id": 10, "tasks": ["13.3", "13.4", "13.5", "13.6", "14.6", "16.3", "17.4", "17.5"] },
    { "id": 11, "tasks": ["19.1", "20.1"] },
    { "id": 12, "tasks": ["20.2", "20.3"] }
  ]
}
```
