# Implementation Plan: Order Lifecycle and Escrow

## Overview

The backend is built in Java 21 on Spring Boot 3.5.16 in `backend/kiosq`. The order of work gets a compiling, testable backend early: build setup, then the database migration, then the pure rule classes with jqwik property tests (these have no Spring or database dependency and can run in parallel), then persistence and the state machine, payments, PIN and buyer actions, the release job, admin and security, and finally Testcontainers integration tests.

Conventions for every task:
- Package by feature under `com.kiosq`, as in design.md. Money is `long` kobo. No `float` or `double` on any money path.
- Pure rule classes take plain records or primitives, not JPA entities, so they test without Spring. `ReleasePolicy` takes a `ReleaseCandidate` record, and `PaymentVerificationPolicy` takes an `ExpectedPayment` record (total kobo and payment reference).
- Property tests use jqwik 1.9.2. Each property is its own `@Property` method, tagged with a comment like `// Feature: order-lifecycle-escrow, Property N: <title>`, and uses the `tries` counts in design.md (1,000 for money, state, ledger, PIN-attempt, release-policy, fee and kobo-to-naira properties; 500 for webhook, mismatch, release job, initiation idempotency, alias and reply-parser properties; at least 100 for the rest).
- Tests never use the network. They use `StubFlutterwaveClient`, `StubNotifier` and a controllable `MutableClock`.
- `VerifyResult` is created in task 3.13 and reused by the client in task 6.1.

## Tasks

- [ ] 1. Project setup
  - [ ] 1.1 Downgrade the pom to Spring Boot 3.5.16 and add dependencies and the jqwik smoke test
    - In `backend/kiosq/pom.xml`: parent 3.5.16; fill `<name>` and `<description>`; keep Java 21; add `jjwt.version` 0.13.0 and `jqwik.version` 1.9.2; do not override `junit-jupiter.version`
    - Replace `spring-boot-starter-webmvc` with `spring-boot-starter-web`, `spring-boot-starter-flyway` with `org.flywaydb:flyway-core`, and remove all Boot 4 `*-test` starters
    - Keep actuator, data-jpa, validation, `flyway-database-postgresql`, postgresql (runtime), `spring-boot-maven-plugin`
    - Add `spring-boot-starter-security`, jjwt-api, jjwt-impl, jjwt-jackson; test scope: `spring-boot-starter-test`, `spring-security-test`, `net.jqwik:jqwik`, `spring-boot-testcontainers`, `org.testcontainers:postgresql`, `org.testcontainers:junit-jupiter`
    - Add `src/test/resources/junit-platform.properties` with `jqwik.database=target/jqwik-database` and `jqwik.reporting.onlyfailures=true`
    - Add `JqwikSmokeTest` (one `@Property`, one Jupiter `@Test`) and confirm `mvn test` runs both engines
    - _Requirements: 16.11, 16.12_

  - [ ] 1.2 Add Dockerfile, .env.example and application configuration
    - `backend/kiosq/Dockerfile`: multi-stage Maven build, Java 21 runtime, heap limits through `JAVA_TOOL_OPTIONS` (about `-Xmx256m`) for 512 MB
    - `.env.example` listing names only, no values: `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`, `JWT_SECRET`, `FLW_SECRET_KEY`, `FLW_WEBHOOK_SECRET_HASH`, `FLW_BASE_URL`, `ORDER_EMAIL_DOMAIN`, `PIN_ENCRYPTION_KEY`, `FRONTEND_ORIGIN`, `BUYER_FEE_BPS`, `SELLER_FEE_BPS`, `MIN_FEE_KOBO`, `MAX_ORDER_KOBO`, `RELEASE_MAX_CONFIRMATION_REQUESTS`, `RELEASE_CONFIRMATION_INTERVAL`
    - `application.properties`: map every variable with the defaults from design.md (fees 0/0/0, max order 5,000,000, `ORDER_EMAIL_DOMAIN` default `usekiosq.shop`, `FLW_BASE_URL` default `https://api.flutterwave.com`, 3 requests, 6 h interval), Flyway validate-on-migrate, session time zone UTC, Hikari pool at least 5, Jackson ISO-8601 without numeric timestamps
    - Ensure `.env` is in `.gitignore`
    - _Requirements: 15.7, 15.10, 14.1_

- [ ] 2. Database migration and test database base
  - [ ] 2.1 Write the Flyway migration `V1__order_lifecycle_escrow.sql`
    - Create `admins`, `sellers`, `products`, `orders`, `ledger_entries`, `disputes`, `audit_entries` exactly as in design.md, with all CHECK, UNIQUE and foreign key constraints
    - Create the `forbid_append_only_change()` function and the row and truncate triggers on `ledger_entries` and `audit_entries`
    - Create the unique expression index `uq_orders_email_short_id` and the state/deadline indexes
    - All money columns `BIGINT`, no role column on `sellers`, no link between `sellers` and `admins`
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.10, 1.11, 1.12, 4.4, 4.6_

  - [ ] 2.2 Add the Testcontainers PostgreSQL base class for integration tests
    - `AbstractPostgresIT` with a shared PostgreSQL container, `@DynamicPropertySource` wiring, a test `PIN_ENCRYPTION_KEY`, the stub client and notifier beans, and a `MutableClock` bean
    - Helper to truncate data between tests, bypassing the append-only triggers through a test-only mechanism (for example dropping data by recreating the schema or a `session_replication_role` setting)
    - _Requirements: 16.11_

  - [ ]* 2.3 Write schema integration tests
    - Migration runs on an empty database and creates seven tables; `sellers` has no role column
    - Negative money, `floor > asking`, `failed_pin_attempts` outside 0 to 5, duplicate `payment_reference` and duplicate ledger key are rejected and leave old rows unchanged
    - Ledger and audit `UPDATE`, `DELETE` and `TRUNCATE` raise errors; an audit row with an `admin_id` that is not in `admins` is rejected
    - Changing an applied migration fails Flyway validation
    - _Requirements: 1.1, 1.2, 1.3, 1.4, 1.7, 1.9, 1.10, 1.11, 1.12_

- [ ] 3. Pure rule classes and their property tests
  - [ ] 3.1 Create common types and the transition table
    - `ErrorCode` enum (all codes in design.md, each with an HTTP status), `ErrorResponse(code, message)`, `ApiException`
    - `OrderState` enum, `OrderTransitions` (allowed map, `isAllowed`, `isTerminal`)
    - `Actor` (BUYER, SELLER, ADMIN, SYSTEM, WEBHOOK; admin carries `admins.id`)
    - _Requirements: 3.1, 3.3, 15.1_

  - [ ]* 3.2 Write property test for the transition table
    - **Property 1: Transition table is the only authority**
    - Generate state pairs and sequences of 1 to 50 requests from CREATED, 1,000 tries
    - **Validates: Requirements 3.1, 3.2, 3.3, 16.2, 16.3**

  - [ ] 3.3 Implement `FeeConfig` and `FeeCalculator`
    - Overflow-safe `floor(price * bps / 10000)`, minimum fee only when bps above 0, `addExact` for total, `INVALID_FEE_CONFIGURATION` when seller fee exceeds price or on overflow
    - Return `Fees(itemPrice, buyerFee, sellerFee, total, payout)`
    - _Requirements: 2.3, 4.10, 12.10, 14.3, 14.4, 14.5, 14.6, 14.9_

  - [ ]* 3.4 Write property test for fee calculation
    - **Property 3: Fee calculation is exact, bounded and reconciles**
    - Oracle uses `BigInteger`; include edge prices up to `Long.MAX_VALUE`; 1,000 tries
    - **Validates: Requirements 2.3, 4.10, 12.10, 14.3, 14.4, 14.5, 14.6, 14.9, 16.1, 16.9**

  - [ ] 3.5 Implement `NairaAmount`, `InitiationRequestBodyWriter`, `InitiationReplyParser` and `PaymentInitiationException`
    - `NairaAmount.fromKobo` and `toKobo` with integer arithmetic only, rejecting negatives, more than two decimals and overflow
    - Writer builds the Flutterwave body with `amount` as a plain JSON number (`BigDecimal`, `WRITE_BIGDECIMAL_AS_PLAIN`) and no `payment_options` field
    - Parser accepts a reply only when JSON, `status` is `"success"` and `data.link` is a non-blank `https://` string
    - _Requirements: 17.2, 17.3, 17.18, 5.8_

  - [ ]* 3.6 Write property tests for kobo/naira conversion and reply parsing
    - **Property 27: Kobo to naira round trip** (1,000 tries; include 0, 1, 99, 100, 101 and the largest allowed total)
    - **Property 35: Initiation reply validation** (parser part, at least 500 generated replies)
    - **Validates: Requirements 16.13, 17.2, 17.18, 16.21**

  - [ ] 3.7 Implement `PinCrypto`, `PinEncryptionKeyProvider` and `PinDecryptionException`
    - AES/GCM/NoPadding, 128-bit tag, random 96-bit IV per encryption, AAD is the 16 bytes of the order UUID, stored as 4-byte ciphertext, 12-byte IV, 16-byte tag
    - Key provider decodes base64 and requires exactly 32 bytes; startup failure names `PIN_ENCRYPTION_KEY` and never includes the value
    - _Requirements: 6.5, 15.10, 15.11, 15.12, 15.13, 15.15, 15.16_

  - [ ]* 3.8 Write property tests for PIN crypto
    - **Property 10: PIN encryption round trip** (1,000 tries, all PINs 0000 to 9999)
    - **Property 11: Fresh IVs and tamper detection**
    - **Property 12: Key validation**
    - **Property 36: PIN is bound to its order** (1,000 tries)
    - **Validates: Requirements 6.5, 15.10, 15.11, 15.12, 15.13, 15.14, 15.15, 15.16, 16.20**

  - [ ] 3.9 Implement `CustomerEmailAlias`
    - `shortId` is the first 12 lowercase hex characters of the UUID without hyphens; `forOrder(uuid, domain)` returns `order-{shortId}@{domain}`
    - Domain validation against `^[a-z0-9.-]+$` (blank or invalid fails startup naming `ORDER_EMAIL_DOMAIN`)
    - _Requirements: 17.15, 17.16_

  - [ ]* 3.10 Write property test for the email alias
    - **Property 34: Customer email alias format and uniqueness** (pure part, 500 generated orders)
    - **Validates: Requirements 16.19, 17.15**

  - [ ] 3.11 Implement `ReleasePolicy`, `ReleaseCandidate`, `ReleaseConfig` and `InspectionWindow`
    - `decide` returns `NONE`, `REQUEST_CONFIRMATION` or `RELEASE` per design.md; window open when `!now.isAfter(deadline)`, release only when `deadline < now`
    - _Requirements: 10.5, 10.10, 11.2, 11.3, 11.4, 11.5_

  - [ ]* 3.12 Write property tests for the release policy and inspection window
    - **Property 18: Release decision** (1,000 tries)
    - **Property 17: Inspection window boundary** (pure boundary part)
    - **Validates: Requirements 10.5, 10.10, 11.2, 11.3, 11.4, 11.5**

  - [ ] 3.13 Implement `VerifyResult`, `ExpectedPayment` and `PaymentVerificationPolicy`
    - `check` returns `Match` only for status successful, exact kobo amount, currency `NGN`, matching reference; `Mismatch` carries expected and reported values
    - _Requirements: 6.2, 6.3, 6.4_

  - [ ]* 3.14 Write property test for payment verification policy
    - **Property 7: Payment is accepted only on an exact verified match** (policy part; includes 1 kobo difference; 500 tries)
    - **Validates: Requirements 6.2, 6.3, 6.4, 16.5**

- [ ] 4. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 5. Persistence, audit, ledger, state machine and order creation
  - [ ] 5.1 Create entities and repositories
    - `Seller`, `Admin`, `Product`, `Order` (`@Version`, no public setter for state or PIN fields, `changeState(OrderState, Permit)`), `LedgerEntry` and `AuditEntry` (`@Immutable`), `Dispute` (array column)
    - `OrderRepository` with `findByIdForUpdate` (`PESSIMISTIC_WRITE`), `findByPaymentReference`, overdue and expired id queries, payout queue query
    - `LedgerEntryRepository.insertIfAbsent` (native `ON CONFLICT DO NOTHING`); `AuditEntryRepository` extends `Repository` with only `insert` and `insertOnce` (no update or delete)
    - `Seller` has no role field; `Admin` has no relation to `Seller`
    - _Requirements: 1.6, 1.10, 1.11, 1.12, 3.8, 4.5_

  - [ ] 5.2 Implement `AuditService` and `LedgerService`
    - `AuditService.record` and `recordOnce(dedupeKey, ...)`; the `REQUIRES_NEW` variant for decrypt-failure rows; `admin_id` set only for ADMIN actors; details never hold PIN, ciphertext, key, token or secret
    - `LedgerService.appendFor(order, from, to)` for PAYMENT_RECEIVED, PAYOUT plus FEE (only when fees above 0) and REFUND, idempotency key `orderId:type`, repeat returns the original row; `heldBalance` and `reconcile`
    - _Requirements: 4.1, 4.2, 4.3, 4.4, 4.5, 3.4, 3.5_

  - [ ] 5.3 Implement `OrderStateMachine` and the `Clock` bean
    - `Propagation.MANDATORY`, `Permit` so only this class sets state, apply timestamps (`delivered_at` plus 24 h `inspection_deadline`, `releasable_at`, `paid_out_at`), call ledger and audit in the same transaction, roll back on any failure
    - `TimeConfig` Clock bean (UTC)
    - _Requirements: 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8, 4.11, 9.1_

  - [ ] 5.4 Implement `FeeProperties`, `TokenService`, `OrderService.create`, public product view and `OrderController` create endpoint
    - `FeeProperties` validated at startup (bps 0 to 10,000; min and max at least 0), naming the invalid property
    - `TokenService`: 32-byte `SecureRandom` base64url token, SHA-256 hash stored, constant-time check, header `X-Order-Token`
    - `OrderService.create`: validate DTO (name 1 to 100, Nigerian phone, address 1 to 300), read price from the database, limit check, `FeeCalculator`, snapshot values, `expires_at = now + 30 min`, audit row in the same transaction, alias collision becomes `INTERNAL_ERROR`
    - `POST /api/v1/orders`; DTOs declare no price, fee, state or email fields; `PublicProductView` and `GET /api/v1/products/{id}` without floor price
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.9, 14.1, 14.2, 14.7, 17.16, 17.17_

  - [ ]* 5.5 Write property tests for the state machine and ledger using fake repositories
    - **Property 2: Transition bookkeeping**
    - **Property 5: Ledger matches order state** (1,000 tries; held balance and received equals held plus out)
    - **Property 6: Ledger append is idempotent**
    - **Validates: Requirements 3.2, 3.4, 4.1, 4.2, 4.3, 4.4, 4.5, 4.7, 4.8, 4.9, 16.2, 16.6, 16.7**

  - [ ]* 5.6 Write tests for order creation
    - **Property 4: Fee and price snapshots do not change**
    - Unit tests: each invalid field gives `VALIDATION_ERROR` naming the field, over-limit gives `ORDER_LIMIT_EXCEEDED`, inactive product gives `PRODUCT_NOT_FOUND`, plain token returned once, audit row rolls back with the order on fault injection
    - **Validates: Requirements 1.8, 14.7, 14.8, 2.1, 2.4, 2.5, 2.6, 2.7, 2.8**

- [ ] 6. Flutterwave client, payment initiation, confirmation and webhook
  - [ ] 6.1 Define `FlutterwaveClient`, request/response records and `StubFlutterwaveClient`
    - Interface with `initiatePayment` and `verify`; `PaymentVerificationException`
    - Stub per reference: configurable verify result or failure, configurable initiation link or failure kind (ERROR, TIMEOUT, UNPARSEABLE); unconfigured reference fails; records `initiateCalls()` (request plus serialised body from `InitiationRequestBodyWriter`) and `verifyCalls()`; no network
    - _Requirements: 5.1, 5.2, 5.3, 5.8, 5.9_

  - [ ] 6.2 Implement `RealFlutterwaveClient` and `FlutterwaveProperties`
    - `@Profile("prod")`, Spring `RestClient`, 3 s connect and 7 s read timeout, bearer key, `POST /v3/payments` and `GET /v3/transactions/verify_by_reference`
    - Convert verified amount with `NairaAmount.toKobo`; every error, timeout or bad reply becomes the matching exception; no retry in the request; never log key, body or customer data
    - Prod startup validator naming `FLW_SECRET_KEY` or `FLW_WEBHOOK_SECRET_HASH` when missing or empty
    - _Requirements: 5.4, 5.5, 5.6, 5.7, 17.2, 17.3, 17.8, 17.13_

  - [ ] 6.3 Implement `PinService`
    - `generate` (cryptographically secure, `%04d`), `generateAndEncrypt(orderId)`, `revealToBuyer` (decrypt at request time), constant-time `matches`
    - On decrypt failure: independent audit row (`REQUIRES_NEW`), order unchanged, `INTERNAL_ERROR` with a generic message
    - _Requirements: 6.5, 9.9, 15.4, 15.12, 15.13_

  - [ ] 6.4 Implement `PaymentInitiationService` and `PaymentInitiationController`
    - `POST /api/v1/orders/{id}/pay` returning only `{ checkoutLink }`
    - Under a row lock: token check (`FORBIDDEN`), `ORDER_EXPIRED`, `INVALID_TRANSITION`, reuse stored link, else generate `KQ-{uuid}` reference with a `PAYMENT_INITIATED` audit row, call the client once, store link; on failure roll back everything and return `PAYMENT_INITIATION_UNAVAILABLE`
    - Read everything from the stored order; redirect URL is `FRONTEND_ORIGIN/orders/{id}` without the token; set lock and statement timeouts of 15 s
    - _Requirements: 17.1, 17.2, 17.3, 17.4, 17.5, 17.6, 17.7, 17.8, 17.9, 17.10, 17.11, 17.12, 17.14, 17.15, 17.16_

  - [ ] 6.5 Implement `PaymentConfirmationService` and the order view endpoint
    - `confirm(reference)`: read without lock, verify outside any transaction, then lock, re-check CREATED, apply `PaymentVerificationPolicy`; on match store encrypted PIN and run CREATED to PAID; on mismatch write an audit row with expected and reported values and return `PAYMENT_NOT_CONFIRMED`; unavailable returns `PAYMENT_VERIFICATION_UNAVAILABLE`
    - Expired or cancelled order with a verified payment: one de-duplicated flagged audit row, no state change; `PAYMENT_REFERENCE_IN_USE` handling
    - `GET /api/v1/orders/{id}` runs `confirm` for CREATED orders that have a reference and returns `OrderView` with `deliveryPin` only for a valid token in PAID or DISPATCHED
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8, 6.9, 6.10, 7.6, 15.4, 15.5_

  - [ ] 6.6 Implement `WebhookService` and `WebhookController`
    - `POST /api/v1/webhooks/flutterwave`: take the raw body, constant-time compare the `verif-hash` header before parsing, 401 plus audit row on failure with no verify call
    - 400 for invalid JSON or missing `tx_ref`; 200 for non-charge events; unknown reference gives one de-duplicated audit row; call `confirm`; 503 plus audit row when verification is unavailable; error shape on every error
    - _Requirements: 6.11, 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8, 7.9, 7.10, 7.11_

  - [ ]* 6.7 Write tests for payment initiation
    - **Property 28: Initiation request carries only stored values**
    - **Property 29: Initiation is idempotent for the Payment_Reference**
    - **Property 30: Failed initiation changes nothing**
    - **Property 31: Initiation guards block Flutterwave calls**
    - **Property 26: Client-supplied price, fee and state are ignored**
    - Use the in-memory fakes; 500 to 1,000 tries per design.md
    - **Validates: Requirements 2.2, 3.9, 5.8, 16.13, 16.14, 16.15, 16.16, 17.1, 17.2, 17.3, 17.4, 17.5, 17.6, 17.7, 17.8, 17.9, 17.10, 17.11, 17.12, 17.13, 17.14, 17.15, 17.16**

  - [ ]* 6.8 Write tests for confirmation and webhook
    - **Property 7: Payment is accepted only on an exact verified match** (service part, including mismatch leaves no ledger entry)
    - **Property 8: Payment confirmation and webhooks are idempotent** (N from 1 to 10, 500 tries)
    - **Property 9: Webhook signature gate**
    - **Validates: Requirements 6.1, 6.7, 6.9, 6.11, 7.1, 7.2, 7.4, 7.7, 16.4, 16.5**

  - [ ]* 6.9 Write real-client tests against a local test server
    - Request path, bearer header, body fields, `amount` as a JSON number token (never quoted, no exponent), no `payment_options` key, email alias in `customer.email`
    - Parse the confirmed reply format; reject non-https, blank or missing link and any status other than `success`; fractional-kobo verify amount rejected; 10 s ceiling and non-2xx handling
    - _Requirements: 5.6, 17.2, 17.3, 17.8, 17.18_

- [ ] 7. Dispatch, delivery PIN and buyer actions
  - [ ] 7.1 Implement seller dispatch
    - `POST /api/v1/seller/orders/{id}/dispatch` with `{deliveryMethod, packedPhotoUrl?}` (URL up to 2,048 characters), ownership check (`FORBIDDEN`), `VALIDATION_ERROR`, `INVALID_TRANSITION`, transition PAID to DISPATCHED with dispatch time and audit row
    - Create `SellerOrderController`
    - _Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6_

  - [ ] 7.2 Implement `DeliveryPinService` and the deliver endpoint
    - `POST /api/v1/seller/orders/{id}/deliver` with `{ "pin": "1234" }`: shape check without database access, row lock, ownership, DISPATCHED check, locked check, constant-time match
    - Match: reset attempts and move to DELIVERED in one transaction. Wrong: persist the incremented count, return outcome `PIN_INCORRECT` with attempts left, lock on the fifth wrong attempt with an audit row requiring admin action. Locked: `ORDER_LOCKED`
    - _Requirements: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7, 9.8, 9.9, 9.10_

  - [ ] 7.3 Implement `BuyerActionService` and buyer endpoints
    - `POST /api/v1/orders/{id}/confirm-delivery`, `POST /api/v1/orders/{id}/disputes`, `GET /api/v1/orders/{id}/return-rules`
    - Validation order: token, shape (reason, note up to 1,000 characters, up to 5 valid URLs), `PHOTOS_REQUIRED`, state, window (`INSPECTION_WINDOW_CLOSED`); create one OPEN dispute and move to DISPUTED
    - _Requirements: 10.1, 10.2, 10.3, 10.4, 10.5, 10.6, 10.7, 10.8, 10.9, 10.10, 10.11_

  - [ ]* 7.4 Write property tests for PIN entry
    - **Property 13: PIN attempt limit** (1,000 tries, sequences of 1 to 20 attempts)
    - **Property 14: Malformed PINs never change state**
    - **Validates: Requirements 9.1, 9.2, 9.3, 9.4, 9.5, 16.8**

  - [ ]* 7.5 Write property test for PIN secrecy
    - **Property 15: PIN secrecy**
    - Serialise every response DTO, audit row and error message for generated orders; buyer view shows the PIN only with a matching token in PAID or DISPATCHED
    - **Validates: Requirements 9.9, 15.4, 15.5**

  - [ ]* 7.6 Write property tests for issue reports and window handling
    - **Property 16: Issue report validation**
    - **Property 17: Inspection window boundary** (service part, including after the release job and before RELEASABLE)
    - **Validates: Requirements 10.2, 10.3, 10.4, 10.5, 10.11, 11.5**

- [ ] 8. Release job
  - [ ] 8.1 Implement `Notifier`, `StubNotifier`, `ReleaseProperties` and `ReleaseJob`
    - `runOnce`: expire CREATED orders past `expires_at` (actor SYSTEM), then process all overdue DELIVERED orders with no limit, each in its own transaction with lock and re-check
    - `REQUEST_CONFIRMATION` through the notifier, counting failed attempts too and recording audit rows; `RELEASE` moves to RELEASABLE with actor SYSTEM; one failing order is logged and skipped and picked up next run
    - _Requirements: 11.2, 11.3, 11.4, 11.7, 11.8, 11.9, 11.10, 11.11, 11.12, 10.10_

  - [ ] 8.2 Implement `ReleaseScheduler`
    - Run `runOnce` on `ApplicationReadyEvent` and every 300,000 ms (`fixedDelay`), with an `AtomicBoolean` guard against overlap
    - _Requirements: 11.1_

  - [ ]* 8.3 Write property tests for the release job
    - **Property 19: Release job is idempotent** (500 tries; second run changes nothing)
    - **Property 20: Unpaid orders expire**
    - **Validates: Requirements 11.6, 11.7, 16.10**

- [ ] 9. Error handling, security, JWT and admin endpoints
  - [ ] 9.1 Implement `GlobalExceptionHandler` and JSON configuration
    - Map `ApiException`, validation and parse errors, optimistic lock to `CONFLICT`, and unexpected errors to `INTERNAL_ERROR` with a generic message; exactly two fields `code` and `message`; no stack trace, class name, SQL or path
    - ISO-8601 UTC `Instant` serialisation with `Z`
    - _Requirements: 15.1, 15.2, 15.9, 7.8_

  - [ ] 9.2 Implement security configuration, JWT filter and principal resolution
    - Stateless `SecurityConfig`; `JwtAuthFilter` (jjwt, `JWT_SECRET`); `PrincipalResolver` maps `SELLER` to the `sellers` table only and `ADMIN` to `admins` only, otherwise 401; `SellerPrincipal` and `AdminPrincipal`
    - Public paths: products, order creation, buyer endpoints, webhook, health; seller paths need SELLER; `/api/v1/admin/**` needs ADMIN; 401 and 403 in the error shape
    - `CorsConfig` allows only `FRONTEND_ORIGIN`
    - _Requirements: 1.13, 12.9, 13.4, 15.6, 8.6_

  - [ ] 9.3 Implement the payout queue and mark-paid
    - `GET /api/v1/admin/payouts` (RELEASABLE, oldest `releasable_at` first, empty list when none), `POST /api/v1/admin/payouts/{orderId}/mark-paid`
    - Trim reference (1 to 100), lock, same reference repeats return the stored result, different gives `TRANSFER_REFERENCE_CONFLICT`, other states `INVALID_TRANSITION`; payout from `price - sellerFee` only; record `admins.id`
    - _Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 12.8, 12.10_

  - [ ] 9.4 Implement dispute list and resolution
    - `GET /api/v1/admin/disputes?status=` (oldest first, invalid filter gives `VALIDATION_ERROR`), `POST /api/v1/admin/disputes/{id}/resolve`
    - REFUND needs a trimmed reference of 1 to 100 characters; RELEASE moves to RELEASABLE; exact REFUND repeat returns the stored result; other non-OPEN gives `DISPUTE_ALREADY_RESOLVED`; unknown id gives `NOT_FOUND`; one audit row with admin, decision, dispute, order and time
    - _Requirements: 13.1, 13.2, 13.3, 13.5, 13.6, 13.7, 13.8, 13.9, 13.10, 13.11, 13.12_

  - [ ] 9.5 Implement admin PIN unlock
    - `POST /api/v1/admin/orders/{id}/unlock-pin`: lock the order, require a locked order, reset the count, issue a new encrypted PIN that invalidates the old one, write an audit row with `admins.id` and time
    - _Requirements: 9.11, 9.12_

  - [ ]* 9.6 Write property tests for admin payout and refund logic
    - **Property 21: Payout queue content and order**
    - **Property 22: Admin actions are idempotent and conflict-safe**
    - **Validates: Requirements 12.1, 12.4, 12.5, 12.6, 12.10, 13.9, 13.10**

  - [ ]* 9.7 Write property tests for response formats
    - **Property 23: Error shape**
    - **Property 24: Timestamps are ISO-8601 UTC**
    - **Property 25: Floor price never leaves the seller**
    - **Validates: Requirements 2.9, 7.8, 15.1, 15.2, 15.3, 15.9**

  - [ ]* 9.8 Write property test for admin identity and role resolution
    - **Property 33: Admin identity and role resolution**
    - A SELLER token is rejected on every admin path; swapped `sub` values give 401; recorded identity equals an existing `admins.id`
    - **Validates: Requirements 1.12, 1.13, 9.11, 12.3, 12.9, 13.5, 13.12, 16.18**

- [ ] 10. Checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

- [ ] 11. Integration tests against Testcontainers PostgreSQL
  - [ ]* 11.1 Write concurrency tests
    - Two threads transition one order: exactly one wins with one audit row; fault-injected ledger or audit failure rolls back the state
    - Ten parallel wrong PINs: exactly five evaluated, order locked; concurrent identical webhooks and concurrent confirmations: one ledger row and one PIN; concurrent first initiations: one reference; confirm versus report race: one wins; concurrent identical mark-paid: one PAYOUT
    - _Requirements: 3.7, 6.7, 7.7, 9.10, 10.7, 11.9, 12.8, 17.7_

  - [ ]* 11.2 Write payment and webhook integration tests
    - Order page triggers verification; unavailable and timeout leave the order unchanged; `PAYMENT_REFERENCE_IN_USE`; webhook duplicate, unknown reference (one audit row after two deliveries), non-charge event, invalid JSON, expired order flagged once, 503 on verify failure
    - _Requirements: 6.6, 6.8, 6.10, 7.2, 7.4, 7.5, 7.6, 7.9, 7.10, 7.11_

  - [ ]* 11.3 Write release job integration tests
    - Spring context test with a clock set days ahead: job runs on `ApplicationReadyEvent`; overdue orders get requests, then release after the maximum; one failing order does not stop others; stub notifier counts failed attempts; disputed orders untouched
    - _Requirements: 11.1, 11.2, 11.3, 11.4, 11.8, 11.11, 11.12, 10.10_

  - [ ]* 11.4 Write security and configuration tests
    - CORS: allowed origin gets headers, other origins get none; `.env.example` lists every variable name and no value; prod profile startup fails naming each missing variable; log capture shows no PIN, token or key
    - _Requirements: 15.6, 15.7, 15.8, 15.10, 15.11, 5.7_

  - [ ]* 11.5 Write admin and role integration tests
    - 401 without a token and 403 with a seller token on every admin path; payout, refund, resolution and unlock store an existing `admins.id`; mismatched `sub` tokens give 401
    - _Requirements: 1.13, 12.9, 13.4, 16.18_

  - [ ]* 11.6 Write structural and immutability tests
    - Source-scan test: only `Order` and `OrderStateMachine` call `changeState` or update `orders.state`; the audit repository has no update or delete method
    - **Property 32: Audit entries are immutable** (at least 100 generated rows; `insertOnce` with the same key N times gives one row)
    - Two fixed order UUIDs sharing the first 12 hex characters: second creation gives `INTERNAL_ERROR` and no row
    - **Validates: Requirements 1.11, 3.8, 7.5, 7.6, 16.17, 17.17**

  - [ ]* 11.7 Write buyer action and PIN integration tests
    - Admin unlock issues a new PIN and the old PIN fails; wrong seller and wrong state leave the count unchanged; decrypt failure writes an independent audit row; disputed order is absent from the payout queue
    - _Requirements: 9.5, 9.6, 9.7, 9.12, 10.10, 15.12_

- [ ] 12. Final checkpoint - Ensure all tests pass
  - Ensure all tests pass, ask the user if questions arise.

## Notes

- Tasks marked with `*` are optional and can be skipped for a faster MVP. Core money logic is still covered by the required pure-class tasks only if their `*` tests are run, so run at least tasks 3.x, 5.5 and 6.8 before real money is used.
- Each task references specific requirements for traceability.
- Pure rule classes (tasks 3.1, 3.5, 3.7, 3.9, 3.13) have no Spring dependency and run in parallel in wave 1.
- Task 6.2 should be followed by one manual Flutterwave sandbox initiation call as a smoke check; this is a manual step, not a coding task.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2"] },
    { "id": 1, "tasks": ["2.1", "3.1", "3.5", "3.7", "3.9", "3.13"] },
    { "id": 2, "tasks": ["2.2", "3.2", "3.3", "3.6", "3.8", "3.10", "3.11", "3.14", "5.1", "9.1"] },
    { "id": 3, "tasks": ["2.3", "3.4", "3.12", "5.2", "6.1", "6.3", "9.2"] },
    { "id": 4, "tasks": ["5.3", "6.2"] },
    { "id": 5, "tasks": ["5.4", "5.5", "6.9", "8.1", "9.3", "9.4", "9.5"] },
    { "id": 6, "tasks": ["5.6", "6.4", "6.5", "7.1", "8.2", "8.3", "9.6", "9.8"] },
    { "id": 7, "tasks": ["6.6", "6.7", "7.2", "7.3", "9.7"] },
    { "id": 8, "tasks": ["6.8", "7.4", "7.5", "7.6", "11.1", "11.2", "11.3", "11.4", "11.5", "11.6", "11.7"] }
  ]
}
```
