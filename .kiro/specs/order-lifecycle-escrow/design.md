# Design Document

## Overview

This design covers the backend core of Kiosq's escrow: the schema, the order state machine, the ledger, payment verification (Flutterwave), the delivery PIN, the inspection window, the scheduled release job, and the admin endpoints. It implements `requirements.md` in this folder and follows the steering files (`product.md`, `tech.md`, `structure.md`, `escrow-rules.md`).

Key design choices, each with its reason:

| Decision | Reason |
|---|---|
| One class, `OrderStateMachine`, owns every state change. The `Order.state` setter needs a `Permit` object that only that class can create. | Requirement 3.8. The compiler enforces it, and a source-scan test backs it up. |
| Every service that changes an order first loads it with `SELECT ... FOR UPDATE` (pessimistic lock). A `@Version` column is a second safety net. | Requirements 3.7, 9.10, 10.7, 11.9, 12.8. The second of two racing requests waits, sees the new state, and gets `INVALID_TRANSITION`. |
| Network calls to Flutterwave happen outside database transactions. The flow is: read, verify over the network, open a transaction, lock, re-check, transition. | A slow Flutterwave call (up to 10 s) must not hold a row lock or a pooled connection. |
| Business rejections that must leave a trace (wrong PIN, payment mismatch, failed decrypt) are returned as a sealed `Outcome` value, not thrown. The controller maps the outcome to an HTTP error. | A thrown exception rolls back the transaction and would erase the attempt counter or audit row. |
| Money rules live in pure, static classes (`FeeCalculator`, `ReleasePolicy`, `PaymentVerificationPolicy`, `OrderTransitions`, `PinCrypto`). | They can be tested with jqwik without a database or Spring context. |
| The ledger is append-only by database trigger, with a unique idempotency key per order and entry type. | Requirements 4.4 to 4.6. The guarantee holds even for code that bypasses the service. |
| The Flutterwave request carries no `payment_options`, so the buyer chooses any method Flutterwave offers. | Requirement 17.3. The steering file `tech.md` was updated accordingly (the bank-transfer default was removed). |
| The customer email sent to Flutterwave is a generated alias `order-{shortId}@{ORDER_EMAIL_DOMAIN}`. | Requirement 17.15. Buyers are not asked for an email, and the alias is never taken from the client. |
| The Delivery PIN is stored encrypted (AES-256-GCM), not hashed. | Requirement 6.5 and 15.4: the buyer must be able to see the PIN again. The steering file `tech.md` was updated accordingly (PINs are stored encrypted, not hashed). |

### Decision: Spring Boot 3.5.16, Java 21, JUnit 5, jqwik 1.9.2

`backend/kiosq/pom.xml` currently uses Spring Boot parent 4.1.2 with Boot 4 starters (`spring-boot-starter-webmvc`, `spring-boot-starter-flyway`, `*-test` starters). `tech.md` says Spring Boot 3. The backend is downgraded to Spring Boot 3.5.x. This removes the Boot 4 and Jackson 3 concerns: Boot 3.5 uses Spring Framework 6.2, Jackson 2 and JUnit 5.

| Item | Decision | What was checked |
|---|---|---|
| Spring Boot | **3.5.16**, the latest 3.5 patch. | [Spring Boot 3.5.16 release announcement](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/) (25 June 2026) and [endoflife.date](https://endoflife.date/spring-boot), which lists 3.5.16 as the last open-source patch of the 3.5 line. |
| Java | 21 (already set in the pom). | Boot 3.5 supports Java 21. |
| JUnit | JUnit Jupiter **5.12.2** with JUnit Platform 1.12.2, as managed by the Boot 3.5.16 BOM. No override. | Read from `spring-boot-dependencies-3.5.16.pom` on Maven Central (`junit-jupiter.version` = 5.12.2). The same BOM manages Flyway 11.7.2, Testcontainers 1.21.4, Jackson 2.21.4, PostgreSQL driver 42.7.11 and surefire 3.5.6. |
| jqwik | **1.9.2**, test scope. | jqwik 1.9.x is the last line built on JUnit Platform 1.x ([jqwik 1.10.1 release notes](https://github.com/jqwik-team/jqwik/releases)). The Gradle module metadata on Maven Central shows jqwik-engine 1.9.2 requires JUnit Platform 1.11.3, which is at or below the Platform 1.12.2 that Boot manages. 1.9.3 declares 1.13.1, above what Boot manages, so it is not used. A smoke project (Boot 3.5.16 parent, `spring-boot-starter-test`, jqwik 1.9.2, one `@Property` and one Jupiter test) ran green with `mvn test`, resolving `junit-platform-engine:1.12.2`. |

Notes:
- jqwik 1.10 and later add an anti-AI usage clause to the license and user guide, and are built for a newer Platform. Staying on 1.9.2 avoids both.
- Spring Boot 3.5 stopped receiving free patches on 30 June 2026 (3.5.16 is the last). For a beta this is acceptable. A later move to Boot 4 is a separate piece of work.
- The jqwik/JUnit combination is pinned by a smoke test that stays in the repository (see Testing Strategy), so a future dependency bump that breaks discovery is caught immediately.

#### Exact pom.xml changes (file: `backend/kiosq/pom.xml`)

1. Parent version: `4.1.2` becomes `3.5.16`.
2. Fill in `<name>kiosq</name>` and a short `<description>` (the empty `<name/>`, `<licenses>`, `<developers>`, `<scm>` stubs can be removed or filled in; they have no effect on the build).
3. Properties: keep `<java.version>21</java.version>`; add `<jjwt.version>0.13.0</jjwt.version>` and `<jqwik.version>1.9.2</jqwik.version>`. Do not set `junit-jupiter.version`.
4. Replace these Boot 4 artifacts:

| Remove | Add or keep (Boot 3.5 name) |
|---|---|
| `spring-boot-starter-webmvc` | `spring-boot-starter-web` |
| `spring-boot-starter-flyway` | `org.flywaydb:flyway-core` (version managed) |
| `spring-boot-starter-actuator-test`, `-data-jpa-test`, `-flyway-test`, `-validation-test`, `-webmvc-test` | none; a single `spring-boot-starter-test` covers them |

5. Keep: `spring-boot-starter-actuator` (health check for Render), `spring-boot-starter-data-jpa`, `spring-boot-starter-validation`, `org.flywaydb:flyway-database-postgresql`, `org.postgresql:postgresql` (runtime).
6. Add (compile scope):
   - `org.springframework.boot:spring-boot-starter-security`
   - `io.jsonwebtoken:jjwt-api:${jjwt.version}`
   - `io.jsonwebtoken:jjwt-impl:${jjwt.version}` (runtime)
   - `io.jsonwebtoken:jjwt-jackson:${jjwt.version}` (runtime)
7. Add (test scope):
   - `org.springframework.boot:spring-boot-starter-test`
   - `org.springframework.security:spring-security-test`
   - `net.jqwik:jqwik:${jqwik.version}`
   - `org.springframework.boot:spring-boot-testcontainers`
   - `org.testcontainers:postgresql` and `org.testcontainers:junit-jupiter` (versions managed by the Boot BOM, 1.21.4)
8. Keep `spring-boot-maven-plugin`. Surefire 3.5.6 (managed) discovers both the Jupiter and jqwik engines with no extra configuration.
9. Add `src/test/resources/junit-platform.properties` with `jqwik.database=target/jqwik-database` and `jqwik.reporting.onlyfailures=true`, so failed seeds are replayed on the next run (Requirement 16.12).

#### Project location (decided)

The Maven project stays in `backend/kiosq/`. The `pom.xml`, the `Dockerfile` (`backend/kiosq/Dockerfile`) and `src/` all live there. Render's Docker build context points at `backend/kiosq`. The steering file `structure.md` was updated accordingly (Maven project in `backend/kiosq`). Nothing is moved by this spec. The frontend folder is also `frontend/kisoq/` and is TypeScript, while `tech.md` says JavaScript; that is outside this spec.

## Architecture

### Layers and packages (package by feature under `com.kiosq`)

Each feature has `controller`, `service`, `repository`, `entity`, `dto` sub-packages as `structure.md` asks. Pure rule classes sit in the feature's `service` package (or `domain` where noted).

```
com.kiosq
  common/
    ApiException, ErrorCode (enum), ErrorResponse(code, message)
    GlobalExceptionHandler            // @RestControllerAdvice
    TimeConfig (Clock bean), JsonConfig (ISO-8601 UTC Instants)
    FeeProperties (@ConfigurationProperties + validation)
    CorsConfig, SecurityConfig, JwtAuthFilter
    Actor (type: BUYER | SELLER | ADMIN | SYSTEM | WEBHOOK, id)
  auth/        // minimal: JWT validation, role claim SELLER / ADMIN resolved against the matching table
               // (account screens out of scope); entity Admin + AdminRepository (admins table)
  seller/      entity Seller (bank details; no role column)
  product/     entity Product (floor price never mapped to a public DTO)
  order/
    controller/  OrderController (buyer), SellerOrderController
    service/     OrderService (create/read), OrderStateMachine, OrderTransitions,
                 DeliveryPinService, BuyerActionService, FeeCalculator, TokenService
    repository/  OrderRepository (findByIdForUpdate, queries for the job)
    entity/      Order, OrderState, DeliveryMethod
    dto/         CreateOrderRequest, CreateOrderResponse, OrderView, DispatchRequest, ...
  payment/
    controller/  WebhookController, PaymentInitiationController (POST /orders/{id}/pay)
    service/     PaymentInitiationService, PaymentConfirmationService, PaymentVerificationPolicy,
                 WebhookService, NairaAmount (pure kobo/naira conversion), PaymentReferenceGenerator
    client/      FlutterwaveClient (interface), StubFlutterwaveClient, RealFlutterwaveClient,
                 VerifyResult, InitiatePaymentRequest, InitiatePaymentResponse, FlutterwaveProperties,
                 InitiationRequestBodyWriter (BigDecimal number amount), InitiationReplyParser
  ledger/
    service/     LedgerService
    repository/  LedgerEntryRepository
    entity/      LedgerEntry, LedgerEntryType
  dispute/
    controller/  (buyer report is in OrderController)
    service/     DisputeService
    entity/      Dispute, DisputeReason, DisputeStatus
  admin/
    controller/  AdminPayoutController, AdminDisputeController, AdminOrderController
    service/     PayoutService, DisputeResolutionService, AdminOrderService
  audit/  (inside common/ if preferred)
    service/     AuditService     entity: AuditEntry
  release/
    service/     ReleaseJob, ReleasePolicy, ReleaseScheduler
  security/crypto/
                 PinCrypto, PinService, PinEncryptionKeyProvider
  notify/        Notifier (interface), StubNotifier
```

`structure.md` lists nine feature packages. `audit`, `release`, `crypto` and `notify` are small additions. If the founder wants exactly nine, `AuditService` and `Notifier` move to `common`, `ReleaseJob` to `order`, and the crypto classes to `order`.

### Order state diagram

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> PAID: verified payment
    CREATED --> EXPIRED: 30 min unpaid (SYSTEM)
    CREATED --> CANCELLED
    PAID --> DISPATCHED: seller
    DISPATCHED --> DELIVERED: correct PIN (seller)
    DELIVERED --> RELEASABLE: buyer confirms, or job after 3 requests
    DELIVERED --> DISPUTED: buyer reports in window
    DISPUTED --> REFUNDED: admin
    DISPUTED --> RELEASABLE: admin
    RELEASABLE --> PAID_OUT: admin
    PAID_OUT --> [*]
    REFUNDED --> [*]
    EXPIRED --> [*]
    CANCELLED --> [*]
```

### Payment initiation sequence

```mermaid
sequenceDiagram
    participant B as Buyer page
    participant C as PaymentInitiationController
    participant S as PaymentInitiationService
    participant DB as PostgreSQL
    participant F as FlutterwaveClient
    B->>C: POST /api/v1/orders/{id}/pay (X-Order-Token)
    C->>S: initiate(orderId, token)
    S->>DB: BEGIN; SELECT order FOR UPDATE
    S->>S: check token (FORBIDDEN), state/expiry (ORDER_EXPIRED, INVALID_TRANSITION)
    alt a checkout link is already stored
        S->>DB: COMMIT
        S-->>B: 200 { checkoutLink } (stored link, no Flutterwave call)
    else no link yet
        opt no Payment_Reference yet
            S->>DB: set payment_reference, audit PAYMENT_INITIATED
        end
        S->>F: initiatePayment(reference, total, NGN, customer, redirect) (10 s limit, no payment_options)
        alt success
            F-->>S: Checkout_Link
            S->>DB: store checkout_link; COMMIT
            S-->>B: 200 { checkoutLink }
        else error, timeout or unparseable reply
            S->>DB: ROLLBACK (reference, audit and link all undone)
            S-->>B: 503 PAYMENT_INITIATION_UNAVAILABLE
        end
    end
    B->>F: opens Checkout_Link, pays with any method Flutterwave offers
    F-->>B: redirect to frontend /orders/{id}
    Note over B,S: The order page then calls GET /orders/{id}, which runs payment verification
```

### Payment confirmation sequence

```mermaid
sequenceDiagram
    participant B as Buyer page / Webhook
    participant S as PaymentConfirmationService
    participant F as FlutterwaveClient
    participant DB as PostgreSQL
    B->>S: confirm(paymentReference)
    S->>DB: read order (no lock)
    alt not CREATED
        S-->>B: current order, no writes
    else CREATED
        S->>F: verify(reference) (10 s timeout, no DB lock held)
        F-->>S: VerifyResult(status, amountKobo, currency, txRef)
        S->>DB: BEGIN; SELECT order FOR UPDATE
        S->>S: re-check state is still CREATED
        S->>S: PaymentVerificationPolicy.check(order, result)
        alt match
            S->>DB: set encrypted PIN, OrderStateMachine CREATED to PAID, ledger PAYMENT_RECEIVED, audit
        else mismatch
            S->>DB: audit(expected vs reported) only
        end
        S->>DB: COMMIT
    end
```

### Request flow rule

Controller (thin, validates input shape) calls one service method. The service method is `@Transactional`, locks the order row, applies rules, calls `OrderStateMachine`, and returns a DTO or an `Outcome`.

## Components and Interfaces

### Error shape (`common`)

```java
public record ErrorResponse(String code, String message) {}   // exactly two fields

public class ApiException extends RuntimeException {
    private final ErrorCode code;     // enum, carries HTTP status
    // message is plain English, never contains SQL, class names, paths or secrets
}
```

`GlobalExceptionHandler` maps:

| Exception | Response |
|---|---|
| `ApiException` | its code and status |
| `MethodArgumentNotValidException`, `ConstraintViolationException`, JSON parse errors | 400 `VALIDATION_ERROR`, message names the field (for example "buyerName must be 1 to 100 characters") |
| optimistic lock failure | 409 `CONFLICT` |
| `AccessDeniedException` / missing JWT | 403 `FORBIDDEN` / 401 `UNAUTHORIZED`, written by Spring Security entry points in the same shape |
| anything else | 500 `INTERNAL_ERROR`, generic message, full detail only in server log (without secrets) |

Codes used: `VALIDATION_ERROR, ORDER_LIMIT_EXCEEDED, PRODUCT_NOT_FOUND, INVALID_FEE_CONFIGURATION, INVALID_TRANSITION, CONFLICT, FORBIDDEN, UNAUTHORIZED, NOT_FOUND, ORDER_EXPIRED, PAYMENT_INITIATION_UNAVAILABLE, PAYMENT_VERIFICATION_UNAVAILABLE, PAYMENT_NOT_CONFIRMED, PAYMENT_REFERENCE_IN_USE, PIN_INCORRECT, ORDER_LOCKED, PHOTOS_REQUIRED, INSPECTION_WINDOW_CLOSED, TRANSFER_REFERENCE_CONFLICT, DISPUTE_ALREADY_RESOLVED, INTERNAL_ERROR`.

Because the body can have only `code` and `message`, extra facts go into the message text (for example `PIN_INCORRECT`: "Wrong PIN. 3 attempts left.").

### Order identifiers and the buyer token (`TokenService`)

- Order id: random UUID.
- `Order_Access_Token`: 32 bytes from `SecureRandom`, base64url encoded (43 characters). Returned once at creation. Only `SHA-256(token)` is stored, as `access_token_hash` (the token has 256 bits of entropy, so a fast hash is enough; BCrypt is not needed).
- Check: hash the presented token and compare with `MessageDigest.isEqual`. Buyer requests send it in the header `X-Order-Token` (a header avoids tokens in URLs and access logs). A missing or wrong token gives `FORBIDDEN`.

### Fee calculation (`FeeCalculator`, pure)

```java
public record Fees(long itemPrice, long buyerFee, long sellerFee, long total, long payout) {}

public final class FeeCalculator {
    public static Fees calculate(long itemPriceKobo, FeeConfig cfg) {
        long buyer  = fee(itemPriceKobo, cfg.buyerFeeBps(),  cfg.minFeeKobo());
        long seller = fee(itemPriceKobo, cfg.sellerFeeBps(), cfg.minFeeKobo());
        if (seller > itemPriceKobo) throw new ApiException(INVALID_FEE_CONFIGURATION);
        long total  = Math.addExact(itemPriceKobo, buyer);   // ArithmeticException -> INVALID_FEE_CONFIGURATION
        return new Fees(itemPriceKobo, buyer, seller, total, itemPriceKobo - seller);
    }

    static long fee(long price, int bps, long min) {
        if (bps == 0) return 0;
        // floor(price * bps / 10_000) without overflow, using bps <= 10_000:
        long calc = (price / 10_000) * bps + ((price % 10_000) * bps) / 10_000;
        return Math.max(calc, min);
    }
}
```

`(price / 10_000) * bps <= price`, and `(price % 10_000) * bps <= 10_000 * 10_000`, so neither term overflows for any non-negative `long`. This is exactly `floor(price * bps / 10000)`. Example check: price 1,999 and 150 bps gives `0 + (1999*150)/10000 = 29`. The only overflow risk is `price + buyerFee`, handled by `addExact`.

`FeeProperties` validates at startup (bps 0 to 10,000, `minFeeKobo >= 0`, `maxOrderKobo >= 0`) with `@Validated` and fails startup naming the property. Defaults: 0, 0, 0, 5,000,000.

### Order creation (`OrderService.create`)

1. Validate the DTO (Bean Validation): buyer name 1 to 100, phone matches a Nigerian number pattern (`^(\+234|234|0)[789][01]\d{8}$` after stripping spaces and dashes), address 1 to 300. Unknown JSON fields (price, fee, state) are ignored by a DTO that does not declare them.
2. Load the product by id where `active = true`, else `PRODUCT_NOT_FOUND`.
3. If `price > maxOrderKobo`, `ORDER_LIMIT_EXCEEDED`.
4. `FeeCalculator.calculate`, build the order with snapshot columns, `expires_at = now + 30 min`, `payment_reference = null` (it is generated by the first payment initiation, Requirement 17.5), token hash.
5. In the same transaction, `AuditService.record(order, null -> CREATED, actor BUYER)`.
6. Return `CreateOrderResponse(orderId, accessToken, totalKobo, expiresAt)`. No floor price anywhere. The buyer then calls `POST /api/v1/orders/{id}/pay` (see "Payment initiation").

### Order state machine (`OrderStateMachine`, `OrderTransitions`)

`OrderTransitions` is a pure table:

```java
public final class OrderTransitions {
    private static final Map<OrderState, Set<OrderState>> ALLOWED = Map.of(
        CREATED,    EnumSet.of(PAID, EXPIRED, CANCELLED),
        PAID,       EnumSet.of(DISPATCHED),
        DISPATCHED, EnumSet.of(DELIVERED),
        DELIVERED,  EnumSet.of(RELEASABLE, DISPUTED),
        DISPUTED,   EnumSet.of(REFUNDED, RELEASABLE),
        RELEASABLE, EnumSet.of(PAID_OUT));
    // terminal states are absent: PAID_OUT, REFUNDED, CANCELLED, EXPIRED
    public static boolean isAllowed(OrderState from, OrderState to) { ... }
    public static boolean isTerminal(OrderState s) { ... }
}
```

`OrderStateMachine` (the only writer of `Order.state`):

```java
@Component
public class OrderStateMachine {
    public static final class Permit { private Permit() {} }
    private static final Permit PERMIT = new Permit();

    @Transactional(propagation = Propagation.MANDATORY)      // must run inside the caller's locked transaction
    public Order transition(Order order, OrderState target, Actor actor, TransitionDetails details) {
        OrderState from = order.getState();
        if (!OrderTransitions.isAllowed(from, target))
            throw new ApiException(INVALID_TRANSITION);       // no audit, no ledger, no mutation
        order.changeState(target, PERMIT);                    // only place state is set
        applyTimestamps(order, target, details);              // dispatched_at, delivered_at + deadline, releasable_at, paid_out_at
        ledgerService.appendFor(order, from, target);         // PAYMENT_RECEIVED / PAYOUT+FEE / REFUND, same transaction
        auditService.record(order, from, target, actor, details);
        return order;                                         // flush happens at commit; any failure rolls everything back
    }
}
```

Rules:
- `MANDATORY` propagation means it cannot run without a transaction. The caller has already done `findByIdForUpdate`.
- Timestamps use the injected `Clock`. `DELIVERED` sets `delivered_at = now` and `inspection_deadline = now + 24 h`. `RELEASABLE` sets `releasable_at`. `PAID_OUT` sets `paid_out_at`.
- An exception from the ledger or audit write propagates, the transaction rolls back, and the order stays in its previous state (3.6, 4.11).
- A source-scan test fails the build if any class other than `Order` and `OrderStateMachine` contains `changeState(` or an update query on the `state` column. Native/JPQL bulk updates on `orders.state` are forbidden.
- Client-supplied `state` values never reach the machine: request DTOs have no state field, and a unit test posts a body and query parameter named `state` and checks they have no effect.

### Ledger service (`LedgerService`)

```java
public enum LedgerEntryType { PAYMENT_RECEIVED, PAYOUT, FEE, REFUND }

@Service
class LedgerService {
    void appendFor(Order o, OrderState from, OrderState to) {
        if (from == CREATED && to == PAID)         append(o, PAYMENT_RECEIVED, +o.total());
        if (to == PAID_OUT) {
            append(o, PAYOUT, -(o.itemPrice() - o.sellerFee()));
            long fees = o.buyerFee() + o.sellerFee();
            if (fees > 0) append(o, FEE, -fees);
        }
        if (to == REFUNDED)                        append(o, REFUND, -o.total());
    }

    // key = orderId + ":" + type
    LedgerEntry append(Order o, LedgerEntryType type, long signedKobo) {
        // INSERT ... ON CONFLICT (idempotency_key) DO NOTHING; then SELECT by key.
        // A repeat returns the original row and writes nothing (4.5).
    }

    long heldBalance(UUID orderId);   // SUM(amount_kobo) for reconciliation and tests
}
```

Why the numbers reconcile: PAID_OUT writes `-(price - sellerFee)` and `-(buyerFee + sellerFee)`, which sum to `-(price + buyerFee) = -total`. So the held balance is 0 after payout. REFUND is `-total`, also 0.

An admin reconciliation query (`LedgerService.reconcile()`) checks, per order, that held balance equals `total` for PAID, DISPATCHED, DELIVERED, RELEASABLE, DISPUTED and equals 0 for PAID_OUT, REFUNDED, and that CREATED, CANCELLED, EXPIRED have zero entries. It is used by tests and can be exposed later.

### Flutterwave client (`payment.client`)

```java
public interface FlutterwaveClient {
    /** Create a hosted-checkout payment. Throws PaymentInitiationException on error, timeout or unparseable reply. */
    InitiatePaymentResponse initiatePayment(InitiatePaymentRequest request);

    /** Verify by Payment_Reference (tx_ref). Throws PaymentVerificationException on error, timeout or unparseable reply. */
    VerifyResult verify(String paymentReference);
}

public record InitiatePaymentRequest(
        String paymentReference,        // sent as tx_ref
        long totalKobo,                 // NairaAmount builds the decimal digits; written as a BigDecimal JSON number, never double
        String currency,                // always "NGN"
        String redirectUrl,             // FRONTEND_ORIGIN + "/orders/" + orderId
        String customerName,
        String customerPhone,
        String customerEmail) {}        // CustomerEmailAlias.forOrder(orderId), never from the client

public record InitiatePaymentResponse(String checkoutLink) {}   // the Checkout_Link

public record VerifyResult(String status, long amountKobo, String currency, String reference) {}
```

The requirement allows verification by transaction id or reference. This design uses the reference because Kiosq creates the `tx_ref` itself and has the reference for webhook and return-page flows. The webhook body also carries a transaction id, which is ignored for the decision (6.9).

**StubFlutterwaveClient** (`@Profile("!prod")`, also the test default):
- Verify side: holds a `Map<String, VerifyResult>` filled by tests via `respondWith(reference, result)`, plus `failWith(reference)` and `delay(...)`. An unconfigured reference throws `PaymentVerificationException` (5.3).
- Initiate side: `respondToInitiate(reference, checkoutLink)` and `failInitiate(reference, kind)` where `kind` is `ERROR`, `TIMEOUT` or `UNPARSEABLE`. An unconfigured reference throws `PaymentInitiationException` (5.9). Every `initiatePayment` call is appended to a list, readable through `initiateCalls()`, with the full `InitiatePaymentRequest` (amount, currency, reference, redirect URL, customer name, phone and email alias) and the serialised Initiation_Request_Body string produced by `InitiationRequestBodyWriter` (the same writer the real client uses), so tests can inspect them and assert that the body has no `payment_options` field and that `amount` is a JSON number token (5.8). `verifyCalls()` records verify references the same way, so tests can assert "no Flutterwave call was made".
- No network calls.

**RealFlutterwaveClient** (`@Profile("prod")`):
- Uses Spring `RestClient` on the JDK HTTP client with connect timeout 3 s and read timeout 7 s, so no call waits longer than 10 s in total. One `RestClient` serves both operations. Authorization header is `Bearer ${FLW_SECRET_KEY}`.
- **Verify**: `GET {baseUrl}/v3/transactions/verify_by_reference?tx_ref={reference}`. Parses `data.status`, `data.amount`, `data.currency`, `data.tx_ref`.
- **Initiate**: see "Payment initiation" below.
- Converts naira to kobo exactly with `NairaAmount.toKobo(BigDecimal)`; a value with more than two decimal places, a negative value, or a value that does not fit a `long` makes the reply unparseable. No `double`.
- Any I/O error, non-2xx status, timeout, or JSON error becomes `PaymentVerificationException` (verify) or `PaymentInitiationException` (initiate). No retry inside a request (5.6, 17.8).
- Never logs the key, the request body with customer details, or the full response body.

**Configuration (`FlutterwaveProperties`)** reads `FLW_SECRET_KEY`, `FLW_WEBHOOK_SECRET_HASH`, `FLW_BASE_URL` (default `https://api.flutterwave.com`), and `ORDER_EMAIL_DOMAIN` (default `usekiosq.shop`, used by `CustomerEmailAlias`). There is no payment-methods setting. A `@Profile("prod")` startup validator fails with "Missing environment variable FLW_SECRET_KEY" (or the other name) when empty (5.7). Values are never included in the message or logs.

### Payment initiation (`PaymentInitiationService`, Requirement 17)

**Endpoint**

```
POST /api/v1/orders/{id}/pay        header X-Order-Token        no request body
200  { "checkoutLink": "https://..." }
```

Nothing from the request body, query string or headers (other than the token) is read. The response has exactly one field. It never contains the secret key, the raw Flutterwave body, the floor price, the PIN, or the payment reference (17.14).

**Flutterwave call (real client).** `POST {FLW_BASE_URL}/v3/payments` (Flutterwave "Standard" hosted payments). JSON body:

```json
{
  "tx_ref": "KQ-<uuid>",
  "amount": 1500.50,
  "currency": "NGN",
  "redirect_url": "<FRONTEND_ORIGIN>/orders/<orderId>",
  "customer": { "email": "order-<12 hex>@<ORDER_EMAIL_DOMAIN>", "name": "<buyer name>", "phonenumber": "<buyer phone>" }
}
```

- `tx_ref` is the Order's Payment_Reference.
- `amount` is a JSON number (Flutterwave v3 expects a number). `NairaAmount.fromKobo(totalKobo)` builds the decimal digits by integer arithmetic only: whole naira from `Math.floorDiv(kobo, 100)`, then a decimal point and exactly two digits from `Math.floorMod(kobo, 100)`. For example 150050 kobo gives `1500.50`, 99 gives `0.99`, 0 gives `0.00`. The client turns those digits into `new BigDecimal(digits)` and the `ObjectMapper` writes it as a plain JSON number with `JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN` enabled (so never `1.5005E3`). No `double` or `float` is used anywhere on the path, and the amount is never written as a string. The same `InitiationRequestBodyWriter` serialises the body for the real client and for the stub, so tests inspect exactly what would be sent.
- `currency` is the constant `NGN`.
- `redirect_url` is built from `FRONTEND_ORIGIN` and the order id. The Order_Access_Token is never put in this URL. The frontend keeps the token in its own storage. Flutterwave appends `status`, `tx_ref` and `transaction_id` to this URL; those query values are never trusted. The order page re-verifies server-side (Requirement 6.6).
- The body has no `payment_options` field. The real client never sends it, so Flutterwave's own defaults apply and the buyer chooses any method Flutterwave offers (Requirement 17.3). The steering file `tech.md` was updated to match (the bank-transfer default was removed).
- `customer.name` and `customer.phonenumber` come from the Order. `customer.email` is required by Flutterwave. The buyer is not asked for an email; the value is the `CustomerEmailAlias` of the order (see "Customer email alias" below). Any email in the client request is ignored (Requirement 17.16).
- Response, confirmed v3 format: `{"status":"success","message":"Hosted Link","data":{"link":"https://checkout.flutterwave.com/v3/hosted/pay/<id>"}}`. `InitiationReplyParser` (pure) accepts a reply only when the body is JSON, `status` equals `"success"`, and `data.link` is a non-blank string that starts with `https://` (Requirement 17.18). Every other reply (different or missing status, missing, null or blank `data.link`, a non-https link, a body that is not JSON) throws `PaymentInitiationException`. Only `data.link` is kept; `message` is ignored.

**What was checked against Flutterwave's documentation.** The older [Flutterwave Standard docs](https://flutterwavedoc.readme.io/v3.0/docs/flutterwave-standard-1) list `customer` (an email is required, name and phonenumber optional), `redirect_url` and `tx_ref` as request fields, and `payment_options` as an optional field. Because the field is optional and the design omits it, Flutterwave's own defaults decide which methods the buyer sees. The user confirmed from Flutterwave's documentation that the v3 initiation reply has the format shown above and that `amount` is sent as a JSON number. Both details are isolated in `RealFlutterwaveClient`, `InitiationRequestBodyWriter` and `InitiationReplyParser`, so a future change touches those classes only.

**Customer email alias (`CustomerEmailAlias`, pure)**

Flutterwave requires a customer email and Kiosq does not ask the buyer for one. Each order gets a generated alias that is not a real inbox.

```java
public final class CustomerEmailAlias {
    /** order-{first 12 lowercase hex chars of the UUID without hyphens}@{domain} */
    public static String shortId(UUID orderId) {
        return orderId.toString().replace("-", "").substring(0, 12).toLowerCase(Locale.ROOT);
    }
    public static String forOrder(UUID orderId, String domain) {
        return "order-" + shortId(orderId) + "@" + domain;
    }
}
```

- The domain comes from `ORDER_EMAIL_DOMAIN` (default `usekiosq.shop`). Startup fails, naming the variable, if it is blank or does not match `^[a-z0-9.-]+$`.
- The alias is computed from the stored order id only. No request body, query parameter or header can change it (17.16). Order creation and payment initiation DTOs declare no email field, and unknown JSON fields are ignored.
- The result always matches `^order-[0-9a-f]{12}@[a-z0-9.-]+$` and is the only email value passed to `InitiatePaymentRequest.customerEmail`.
- **Collision guard (17.17).** `orders` has a unique expression index on the same 12 characters (see the migration). If an order insert violates that index, `OrderService.create` rolls back, creates no order, and returns `INTERNAL_ERROR` with the generic message. With random UUIDs the chance is negligible; the index makes it impossible for two orders to share an alias, and a test forces the case with fixed UUIDs.

**Flow (`PaymentInitiationService.initiate(orderId, token)`)**, one database transaction that spans the Flutterwave call:

1. `findByIdForUpdate(orderId)`. Unknown id or non-matching token hash: `FORBIDDEN`, no Flutterwave call (17.11). Unknown ids give `FORBIDDEN` too, so the endpoint does not reveal which ids exist.
2. State check, in this order, all without any Flutterwave call and without changing the order:
   - state `EXPIRED`, or `CREATED` with `expires_at <= now`: `ORDER_EXPIRED` (17.9). The order is not moved to `EXPIRED` here; the release job does that.
   - any other state except `CREATED`: `INVALID_TRANSITION` (17.10).
3. If `checkout_link` is already stored, return it (allowed by 17.6) with no Flutterwave call. The first link is reused for as long as the order is `CREATED` and unexpired.
4. If `payment_reference` is null, generate `KQ-` plus a random UUID, store it, and write one audit row `PAYMENT_INITIATED` (actor `BUYER`) (17.5).
5. Call `FlutterwaveClient.initiatePayment` with values read only from the stored order (17.2, 17.4), at most once (17.8).
6. Success: store `checkout_link`, commit, return the link. No ledger row is written, and the state does not change (17.12).
7. `PaymentInitiationException` (error, 10 s timeout, unparseable reply): throw `ApiException(PAYMENT_INITIATION_UNAVAILABLE)`. The exception rolls back the transaction, so the reference, the audit row and the link are all undone and the order is exactly as before the request (Requirement 16.16). The next request starts again from step 1.

**Concurrency (17.7).** Step 1's row lock serialises concurrent requests for one order. The second request waits, then finds either the stored link (step 3) or, after a rollback, no reference, in which case it generates one itself. In every outcome the order ends with exactly one `payment_reference`, and every Flutterwave call for that order uses the reference that is stored at the time of the call.

**Why the call runs inside the transaction.** The earlier rule "no network call inside a transaction" is kept for verification and the release job. Initiation is the exception: Requirement 16.16 asks that a failed initiation leave the Payment_Reference as it was before, and holding the lock until the call returns is the simplest way to guarantee that and to guarantee 17.7. The cost is one database connection and one row lock held for at most about 10 s, for the buyer's own order only. Two guards limit the damage: the call has a hard 10 s ceiling, and the transaction has `lock_timeout` and a statement timeout of 15 s. The Hikari pool is set to at least 5 connections, and a burst of initiations beyond that only queues buyers, because beta traffic is a handful of orders.

**Stub behaviour in tests.** `StubFlutterwaveClient.initiateCalls()` lets every property in Requirement 16.13 to 16.16 assert exactly what was sent, and `verifyCalls()` and `initiateCalls()` both being empty is the assertion for "no Flutterwave call" in 17.9 to 17.11.

**Kobo and naira conversion (`NairaAmount`, pure)**

```java
public final class NairaAmount {
    /** 150050 -> "1500.50" (decimal digits only; the client wraps them in new BigDecimal(...)). Throws IllegalArgumentException for negative input. */
    public static String fromKobo(long kobo) {
        if (kobo < 0) throw new IllegalArgumentException("negative amount");
        return Math.floorDiv(kobo, 100) + "." + String.format("%02d", Math.floorMod(kobo, 100));
    }
    /** "1500.50" or BigDecimal 1500.5 -> 150050; rejects more than 2 decimals, negatives, overflow. */
    public static long toKobo(BigDecimal naira) {
        if (naira.signum() < 0) throw new IllegalArgumentException("negative amount");
        return naira.movePointRight(2).longValueExact();   // ArithmeticException if fractional kobo or overflow
    }
}
```

`toKobo` is also what `RealFlutterwaveClient.verify` uses for the verified amount, so one conversion is tested by one property (Property 27).

### Payment verification policy and service

`PaymentVerificationPolicy` is pure:

```java
public sealed interface Verdict permits Verdict.Match, Verdict.Mismatch {}
static Verdict check(Order o, VerifyResult r) {
    boolean ok = "successful".equalsIgnoreCase(r.status())
              && r.amountKobo() == o.getTotalKobo()
              && "NGN".equals(r.currency())
              && o.getPaymentReference().equals(r.reference());
    // Mismatch carries expected/reported values for the audit row
}
```

`PaymentConfirmationService.confirm(String paymentReference)` (called by the webhook and by the order page):

1. Read the order by reference without a lock. Not found (including an order that has never been initiated, which has no reference): return `NotFound`. State not CREATED: return the current order, no writes (6.7).
2. State is `EXPIRED` or `CANCELLED`: the webhook path verifies and, on a match, writes one de-duplicated "flagged for admin review" audit row and changes nothing else (7.6). The buyer-page path just returns the order.
3. Call `FlutterwaveClient.verify` outside any transaction. On `PaymentVerificationException`, return `Outcome.Unavailable` (maps to 503 or `PAYMENT_VERIFICATION_UNAVAILABLE`) and write an audit row for the webhook case (7.10).
4. Open a transaction, `findByIdForUpdate`, re-check `state == CREATED` (a concurrent request may have won; then return the current order unchanged).
5. `PaymentVerificationPolicy.check`. On `Mismatch`: write an audit row with expected and reported values and return `Outcome.NotConfirmed` (maps to `PAYMENT_NOT_CONFIRMED`). The audit row is committed because no exception is thrown.
6. On `Match`: generate the PIN (`PinService.generateAndEncrypt`), store ciphertext, IV, and tag on the order, then `OrderStateMachine.transition(order, PAID, ...)`, which appends `PAYMENT_RECEIVED` and the audit row.

Idempotency and races: the second concurrent confirmation waits at the row lock, sees `PAID`, and returns the order. The unique indexes on `orders.payment_reference` and `ledger_entries.idempotency_key` are the last line of defence. Two confirmations therefore give one PIN, one ledger row, and one transition (6.7, 7.7).

`PAYMENT_REFERENCE_IN_USE` (6.8): returned if a confirmation request carries a reference that belongs to an order other than the one named in the same request (order page path with a mismatched reference), or if a unique-constraint violation on `payment_reference` occurs. Both orders are untouched.

The order page endpoint `GET /api/v1/orders/{id}` calls `confirm` first when the order is `CREATED` and has a reference (6.6), because the free server may have slept through the webhook.

### Webhook handler (`WebhookController`, `WebhookService`)

```
POST /api/v1/webhooks/flutterwave
Header: verif-hash: <secret hash>
```

1. The controller takes the body as a raw `String` so it can check the signature before parsing.
2. Compare the `verif-hash` header with `FLW_WEBHOOK_SECRET_HASH` using `MessageDigest.isEqual` on UTF-8 bytes (constant time). A missing, empty, or wrong value: write one audit row for the rejected request (no payload, no secret) and return 401 with the error shape. `FlutterwaveClient.verify` is not called (6.11, 7.2).
3. Parse JSON. Invalid JSON or no `data.tx_ref`: 400 `VALIDATION_ERROR` (7.11).
4. Event other than `charge.completed` with a successful status: 200, no changes (7.9).
5. Find the order by `tx_ref`:
   - Unknown reference: 200, one audit row keyed by `dedupe_key = "unknown-ref:" + ref`; a repeat does not add a row (unique index on `dedupe_key`, insert with `ON CONFLICT DO NOTHING`) (7.5).
   - Otherwise call `PaymentConfirmationService.confirm(ref)` and map: confirmed, already processed, not confirmed, expired/cancelled flagged: 200. Verification unavailable: 503 with the error shape and one audit row (7.10).
6. The amount and status in the webhook body are never used for the decision (6.9).

The webhook has no JWT. `SecurityConfig` permits `/api/v1/webhooks/flutterwave` and relies on the signature.

### PIN generation and encryption (`security.crypto`)

**Key** (`PinEncryptionKeyProvider`): reads `PIN_ENCRYPTION_KEY`, base64-decodes it, requires exactly 32 bytes, and builds a `SecretKeySpec(bytes, "AES")`. On failure (missing, empty, invalid base64, wrong length) startup fails with a message that names `PIN_ENCRYPTION_KEY` and never includes the value (15.10, 15.11). The check runs in every profile; tests supply a fixed key.

**Cipher**: `AES/GCM/NoPadding`, 128-bit tag, 96-bit (12-byte) IV from `SecureRandom`, new for every encryption (15.13).

**Stored layout** (three `BYTEA` columns, so each part can be checked by the schema):

| Column | Size | Content |
|---|---|---|
| `pin_ciphertext` | 4 bytes | AES-GCM ciphertext of the 4 ASCII digits |
| `pin_iv` | 12 bytes | random IV |
| `pin_tag` | 16 bytes | GCM authentication tag |

The JCE returns `ciphertext || tag` from `doFinal`; `PinCrypto` splits it into the first 4 bytes and last 16 bytes for storage, and joins them again before decrypting.

**Associated data (AAD)**: the 16 bytes of the order UUID. This is the PIN_Binding_Data required by Requirements 15.15 and 15.16. `PinCrypto.encrypt` and `decrypt` pass it to the cipher with `updateAAD(uuidBytes)` before processing the data, where `uuidBytes` is the most-significant 8 bytes then the least-significant 8 bytes of the UUID, big-endian. A ciphertext is therefore valid only for its own order: copying one order's PIN columns onto another order fails authentication and is handled as a decrypt failure (15.12).

```java
public final class PinCrypto {
    public record Sealed(byte[] ciphertext, byte[] iv, byte[] tag) {}
    public static Sealed encrypt(SecretKey key, UUID orderId, String pin4Digits) { ... }
    public static String decrypt(SecretKey key, UUID orderId, Sealed sealed)
            throws PinDecryptionException { ... }   // AEADBadTagException -> PinDecryptionException
}

@Service
public class PinService {
    String generate();                              // SecureRandom.nextInt(10_000), zero-padded "%04d"
    Sealed generateAndEncrypt(UUID orderId);        // returns sealed + the plain PIN only to the caller in the same call
    String revealToBuyer(Order o);                  // decrypts at request time (15.4)
    boolean matches(Order o, String submitted);     // constant-time compare
}
```

**Constant-time compare**: both values are 4-character digit strings converted to UTF-8 bytes, then `MessageDigest.isEqual(a, b)`. Submitted values are validated as exactly four digits before the comparison, so lengths are always equal.

**Decrypt failure** (15.12): `PinDecryptionException` is caught in `PinService`, one audit row is written in a new transaction (`REQUIRES_NEW`, no PIN or key content), the order is unchanged, and the caller gets `INTERNAL_ERROR` with a generic message.

**What a PIN never touches**: `Order` has no getter that returns the plain PIN; the three PIN columns are excluded from every DTO, `toString()`, log statement, and audit `details`. A test serialises every response DTO and audit row for a generated order and checks that neither the PIN nor the ciphertext appears.

**Buyer view of the PIN**: `OrderView` includes `deliveryPin` only when the request carries a valid `X-Order-Token` and the state is `PAID` or `DISPATCHED`. In every other case the field is absent. A bad token gives `FORBIDDEN` with no PIN digit in the body (15.4, 15.5).

### Delivery PIN entry and attempt limit (`DeliveryPinService`)

```
POST /api/v1/seller/orders/{id}/deliver     body: { "pin": "1234" }     role SELLER
```

```java
sealed interface PinOutcome permits Delivered, Wrong, Locked {}

@Transactional
PinOutcome submit(UUID sellerId, UUID orderId, String pin) {
    // 0. Controller already rejected pin not matching ^\d{4}$ with VALIDATION_ERROR (no DB access, no count change)
    Order o = orders.findByIdForUpdate(orderId);          // SELECT ... FOR UPDATE: serialises concurrent attempts
    if (!o.getSellerId().equals(sellerId)) throw FORBIDDEN;
    if (o.getState() != DISPATCHED)        throw INVALID_TRANSITION;
    if (o.isPinLocked())                   return new Locked();             // ORDER_LOCKED, count untouched
    if (pinService.matches(o, pin)) {
        o.resetFailedPinAttempts();
        stateMachine.transition(o, DELIVERED, SELLER, ...);   // sets delivered_at, inspection_deadline = +24h
        return new Delivered(o);
    }
    o.incrementFailedPinAttempts();                       // persisted: no exception thrown
    if (o.getFailedPinAttempts() >= 5) {
        o.lockPin();
        audit.record(o, "PIN_LOCKED_ADMIN_ACTION_REQUIRED");
    }
    return new Wrong(5 - o.getFailedPinAttempts());       // controller: 422 PIN_INCORRECT "N attempts left"
}
```

Why the row lock matters: without it, ten parallel wrong guesses could each read count 0 and all be evaluated. With `FOR UPDATE`, attempts run one at a time, the fifth wrong one sets the lock, and the sixth sees `pin_locked = true` and is rejected even with the correct PIN (9.5, 9.10). The database also has `CHECK (failed_pin_attempts BETWEEN 0 AND 5)`.

The reset of the attempt count happens inside the same transaction as the move to `DELIVERED` (9.8).

Admin unlock (`POST /api/v1/admin/orders/{id}/unlock-pin`): lock the order, require `pin_locked = true` (else `INVALID_TRANSITION`), reset the count to 0, set `pin_locked = false`, generate and store a new encrypted PIN (the old PIN stops working because the old ciphertext is overwritten), and write an audit row (`PIN_UNLOCKED`, `actor_type = ADMIN`, `admin_id = admins.id`) with the time. The new PIN is shown to the buyer by the normal order view.

### Buyer confirmation and issue reporting (`BuyerActionService`)

```
POST /api/v1/orders/{id}/confirm-delivery        header X-Order-Token
POST /api/v1/orders/{id}/disputes                header X-Order-Token, body { reason, note?, photoUrls[] }
GET  /api/v1/orders/{id}/return-rules            plain text for the report screen
```

Confirm: verify token, lock, state must be `DELIVERED`, `transition(RELEASABLE, BUYER)`.

Report: verify token, validate input, lock, then:
1. state must be `DELIVERED`, else `INVALID_TRANSITION`.
2. `InspectionWindow.isOpen(now, deadline)` must hold, else `INSPECTION_WINDOW_CLOSED`.
3. Create one `Dispute(OPEN)` with reason, note, photo URLs; `transition(DISPUTED, BUYER)`.

Validation order: token (`FORBIDDEN`), shape rules (`VALIDATION_ERROR`: reason in enum, note at most 1,000 characters, at most 5 URLs, each a valid `http`/`https` URL), then `PHOTOS_REQUIRED` (reason is not `NOT_DELIVERED_OR_DELAYED` and no URLs), then state, then window. A failure at any step leaves everything unchanged because validation runs before any write.

`InspectionWindow` is a pure helper: the window is open when `!now.isAfter(deadline)`. The release job selects orders where `deadline < now`. These two rules use the same boundary, so an order is never both reportable and releasable at the same instant.

The unique index on `disputes.order_id` allows one dispute per order.

### Release job (`release`)

```java
public final class ReleasePolicy {
    public enum Action { NONE, REQUEST_CONFIRMATION, RELEASE }
    public static Action decide(Order o, Instant now, ReleaseConfig cfg) {
        if (o.getState() != DELIVERED) return NONE;
        if (!o.getInspectionDeadline().isBefore(now)) return NONE;          // window still open
        int n = o.getConfirmRequestCount();
        Instant last = o.getLastConfirmRequestAt();
        boolean intervalPassed = last == null || !last.plus(cfg.interval()).isAfter(now);
        if (n < cfg.maxRequests()) return intervalPassed ? REQUEST_CONFIRMATION : NONE;
        return intervalPassed ? RELEASE : NONE;
    }
}
```

Defaults: `maxRequests = 3`, `interval = 6 h`, both from `ReleaseProperties`.

`ReleaseJob.runOnce()`:
1. `expireUnpaid`: select `CREATED` orders with `expires_at < now` (equivalently older than 30 minutes). For each order, in its own transaction: lock, re-check still `CREATED`, `transition(EXPIRED, SYSTEM)`.
2. `processOverdueDelivered`: select ids of `DELIVERED` orders with `inspection_deadline < now` ordered by deadline (no limit, so a long sleep is caught up in one run). For each id, in its own `TransactionTemplate` transaction: lock, re-check state and `ReleasePolicy.decide`:
   - `REQUEST_CONFIRMATION`: call `Notifier.requestConfirmation(order)`. On success or failure, increment `confirm_request_count`, set `last_confirm_request_at = now`, and write an audit row (`CONFIRMATION_REQUESTED` or `CONFIRMATION_REQUEST_FAILED`). The attempt counts either way (11.12).
   - `RELEASE`: `transition(RELEASABLE, SYSTEM)`.
3. Each order is wrapped in try/catch. A failure is logged (order id only) and the loop continues; the order is picked up again on the next run (11.8).

Confirmation attempts are stored as two columns on `orders` plus audit rows, so the six-table schema in the requirements is unchanged.

Scheduling (`ReleaseScheduler`):
```java
@EventListener(ApplicationReadyEvent.class) void onStartup() { job.runOnce(); }   // catch-up, well within 60 s
@Scheduled(fixedDelay = 300_000, initialDelay = 300_000) void every5Minutes() { job.runOnce(); }
```
`fixedDelay` prevents overlap within one instance. A static `AtomicBoolean` guard skips a run if one is already in progress. If the free server sleeps for hours, the first run after wake-up processes everything overdue. Re-running with no new data changes nothing, because a second run finds either an order whose interval has not passed, or no remaining orders (11.6). In the first catch-up run an old order gets its first confirmation request, not an immediate release; release needs the three requests spaced 6 hours apart, as the requirements say.

The stub `Notifier` records the request and makes no network call. Real email through Resend is out of scope.

### Admin endpoints (`admin`)

All under `/api/v1/admin/**`, restricted to role `ADMIN` (JWT). A missing token gives 401 and a non-admin (including any SELLER token) gives 403, both in the error shape. The acting admin's identity (`Admin_Identity`) is always `admins.id`, taken from the authenticated principal and never from the request body.

| Method and path | Purpose |
|---|---|
| `GET /api/v1/admin/payouts` | Payout queue: `RELEASABLE` orders, oldest `releasable_at` first. Fields: orderId, payoutKobo, sellerFeeKobo, bankName, accountNumber, accountName. Empty list when none. |
| `POST /api/v1/admin/payouts/{orderId}/mark-paid` | body `{ "transferReference": "..." }` |
| `GET /api/v1/admin/disputes?status=` | List, oldest first. Filter must be `OPEN`, `RESOLVED_REFUND` or `RESOLVED_RELEASE`, else `VALIDATION_ERROR`. |
| `POST /api/v1/admin/disputes/{id}/resolve` | body `{ "decision": "REFUND"|"RELEASE", "refundTransferReference"?: "..." }` |
| `POST /api/v1/admin/orders/{id}/unlock-pin` | see PIN section |

Mark paid (`PayoutService.markPaid`):
1. Trim the reference; length 1 to 100, else `VALIDATION_ERROR`.
2. Lock the order.
3. State `PAID_OUT`: same stored reference returns the stored result with no writes; a different one returns `TRANSFER_REFERENCE_CONFLICT`.
4. State other than `RELEASABLE`: `INVALID_TRANSITION`.
5. Store `payout_reference` and `paid_out_by` (= `admins.id`), then `transition(PAID_OUT, ADMIN)`, which writes `PAYOUT` (and `FEE` when fees are above 0) and one audit row.
6. Payout amount comes only from `price - seller_fee` on the order. The request has no amount field.

Concurrent identical requests: the second waits at the lock, sees `PAID_OUT` with the same reference, and returns the same result.

Resolve dispute (`DisputeResolutionService.resolve`):
- Validate decision and, for REFUND, a trimmed reference of 1 to 100 characters.
- Lock the dispute's order, then the dispute. Unknown id: `NOT_FOUND`.
- Dispute `OPEN`: `REFUND` sets `RESOLVED_REFUND`, stores the refund reference and `resolved_by` (= `admins.id`), and `transition(REFUNDED)` writes the `REFUND` entry for the full total. `RELEASE` sets `RESOLVED_RELEASE` and `transition(RELEASABLE)`. One audit row with admin, decision, dispute id, order id, time.
- Dispute `RESOLVED_REFUND` and the request is `REFUND` with the same trimmed reference: return the stored result, write nothing.
- Any other non-`OPEN` case: `DISPUTE_ALREADY_RESOLVED`.

### Security configuration

- Stateless Spring Security. `JwtAuthFilter` validates an HMAC-signed JWT (jjwt, secret from `JWT_SECRET`), reads `sub` (a UUID) and a `role` claim (`SELLER` or `ADMIN`).
- **Role resolution (1.13).** A small `PrincipalResolver` maps the claim to exactly one table: `SELLER` looks up `sub` in `sellers` only, `ADMIN` looks up `sub` in `admins` only. There is no fallback to the other table. If the row does not exist (for example a SELLER token whose `sub` is an `admins.id`, or the reverse, or a deleted account), the request is rejected with 401. The resulting principal is `SellerPrincipal(id)` or `AdminPrincipal(id)`, with authority `ROLE_SELLER` or `ROLE_ADMIN`. Admin services accept only `AdminPrincipal`, so a seller's UUID can never be written into an admin column, and the foreign keys to `admins(id)` back this up in the database.
- Public: `GET /api/v1/products/**`, `POST /api/v1/orders`, buyer endpoints (guarded by the order token, not JWT), the webhook, and health.
- Seller endpoints need `SELLER`. Admin endpoints need `ADMIN`. Ownership is always checked inside the service (`order.sellerId == principal`).
- CORS allows only the origin in `FRONTEND_ORIGIN`. Other origins get no allow headers (15.6).
- Seller accounts live in `sellers` and admin accounts in `admins`; the tables are independent and neither has a foreign key to the other. Signup, login and admin creation are out of scope; admin rows are inserted by the founder with SQL until a later spec adds an admin tool.

### Timestamps and JSON

Entities use `Instant` (columns `TIMESTAMPTZ`, session time zone UTC). The JSON mapper writes `Instant` as ISO-8601 with `Z` (for example `2026-11-01T10:15:30Z`) and does not write timestamps as numbers.

### REST surface summary

| Path | Caller | Notes |
|---|---|---|
| `POST /api/v1/orders` | buyer | returns id and token once |
| `POST /api/v1/orders/{id}/pay` | buyer + token | returns `{ checkoutLink }`; creates the Payment_Reference on first call |
| `GET /api/v1/orders/{id}` | buyer + token | runs payment confirmation when `CREATED`; includes PIN in `PAID` and `DISPATCHED` |
| `POST /api/v1/orders/{id}/confirm-delivery` | buyer + token | |
| `POST /api/v1/orders/{id}/disputes` | buyer + token | |
| `GET /api/v1/orders/{id}/return-rules` | buyer + token | |
| `POST /api/v1/webhooks/flutterwave` | Flutterwave | signature |
| `POST /api/v1/seller/orders/{id}/dispatch` | seller | `{deliveryMethod, packedPhotoUrl?}` |
| `POST /api/v1/seller/orders/{id}/deliver` | seller | `{pin}` |
| `/api/v1/admin/...` | admin | see above |

## Data Models

### Flyway migration `V1__order_lifecycle_escrow.sql`

Applied through Flyway only; never edited after applying. Money columns are `BIGINT` kobo. Extensions are avoided (UUIDs are generated by the application).

```sql
-- admins: independent of sellers (no foreign key either way, no role column on sellers)
CREATE TABLE admins (
    id              UUID PRIMARY KEY,
    email           VARCHAR(254) NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,                  -- BCrypt
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE sellers (
    id              UUID PRIMARY KEY,
    email           VARCHAR(254) NOT NULL UNIQUE,
    password_hash   VARCHAR(100) NOT NULL,                  -- BCrypt
    display_name    VARCHAR(100) NOT NULL,
    bank_name       VARCHAR(100),
    account_number  VARCHAR(10),
    account_name    VARCHAR(100),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT seller_bank_all_or_none CHECK (
        (bank_name IS NULL AND account_number IS NULL AND account_name IS NULL)
        OR (bank_name IS NOT NULL AND account_number IS NOT NULL AND account_name IS NOT NULL
            AND account_number ~ '^[0-9]{10}$'
            AND char_length(bank_name) BETWEEN 1 AND 100
            AND char_length(account_name) BETWEEN 1 AND 100))
);

CREATE TABLE products (
    id                  UUID PRIMARY KEY,
    seller_id           UUID NOT NULL REFERENCES sellers(id),
    name                VARCHAR(150) NOT NULL,
    description         TEXT,
    image_url           VARCHAR(2048),
    asking_price_kobo   BIGINT NOT NULL CHECK (asking_price_kobo >= 0),
    floor_price_kobo    BIGINT NOT NULL CHECK (floor_price_kobo >= 0),
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT floor_not_above_asking CHECK (floor_price_kobo <= asking_price_kobo)
);

CREATE TABLE orders (
    id                      UUID PRIMARY KEY,
    product_id              UUID NOT NULL REFERENCES products(id),
    seller_id               UUID NOT NULL REFERENCES sellers(id),
    state                   VARCHAR(12) NOT NULL CHECK (state IN
        ('CREATED','PAID','DISPATCHED','DELIVERED','RELEASABLE','PAID_OUT','DISPUTED','REFUNDED','CANCELLED','EXPIRED')),
    -- snapshot money (kobo)
    item_price_kobo         BIGINT NOT NULL CHECK (item_price_kobo >= 0),
    buyer_fee_kobo          BIGINT NOT NULL CHECK (buyer_fee_kobo >= 0),
    seller_fee_kobo         BIGINT NOT NULL CHECK (seller_fee_kobo >= 0),
    total_kobo              BIGINT NOT NULL CHECK (total_kobo >= 0),
    CONSTRAINT total_is_price_plus_buyer_fee CHECK (total_kobo = item_price_kobo + buyer_fee_kobo),
    CONSTRAINT seller_fee_within_price      CHECK (seller_fee_kobo <= item_price_kobo),
    -- buyer contact
    buyer_name              VARCHAR(100) NOT NULL,
    buyer_phone             VARCHAR(20)  NOT NULL,
    delivery_address        VARCHAR(300) NOT NULL,
    -- access and payment
    access_token_hash       CHAR(64)     NOT NULL,           -- hex SHA-256
    payment_reference       VARCHAR(100) UNIQUE,             -- NULL until the first payment initiation; UNIQUE allows many NULLs
    checkout_link           VARCHAR(2048),                   -- Flutterwave hosted-checkout URL, set by the first successful initiation
    CONSTRAINT reference_once_paid CHECK (
        state IN ('CREATED','EXPIRED','CANCELLED') OR payment_reference IS NOT NULL),
    -- encrypted delivery PIN (AES-256-GCM); NULL until PAID
    pin_ciphertext          BYTEA CHECK (pin_ciphertext IS NULL OR octet_length(pin_ciphertext) = 4),
    pin_iv                  BYTEA CHECK (pin_iv IS NULL OR octet_length(pin_iv) = 12),
    pin_tag                 BYTEA CHECK (pin_tag IS NULL OR octet_length(pin_tag) = 16),
    failed_pin_attempts     INTEGER NOT NULL DEFAULT 0 CHECK (failed_pin_attempts BETWEEN 0 AND 5),
    pin_locked              BOOLEAN NOT NULL DEFAULT FALSE,
    -- dispatch
    delivery_method         VARCHAR(15) CHECK (delivery_method IN ('SELLER','TRUSTED_PERSON','COURIER')),
    packed_photo_url        VARCHAR(2048),
    -- release bookkeeping
    confirm_request_count   INTEGER NOT NULL DEFAULT 0 CHECK (confirm_request_count >= 0),
    last_confirm_request_at TIMESTAMPTZ,
    -- payout / refund records
    payout_reference        VARCHAR(100),
    paid_out_by             UUID REFERENCES admins(id),      -- Admin_Identity
    -- timestamps (UTC)
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at              TIMESTAMPTZ NOT NULL,
    paid_at                 TIMESTAMPTZ,
    dispatched_at           TIMESTAMPTZ,
    delivered_at            TIMESTAMPTZ,
    inspection_deadline     TIMESTAMPTZ,
    releasable_at           TIMESTAMPTZ,
    paid_out_at             TIMESTAMPTZ,
    version                 BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pin_columns_together CHECK (
        (pin_ciphertext IS NULL) = (pin_iv IS NULL) AND (pin_iv IS NULL) = (pin_tag IS NULL))
);
-- Customer_Email_Alias collision guard (Requirement 17.17): no two orders share the first 12 hex characters of the id
CREATE UNIQUE INDEX uq_orders_email_short_id ON orders ((substr(replace(id::text, '-', ''), 1, 12)));
CREATE INDEX idx_orders_state_deadline ON orders (state, inspection_deadline);
CREATE INDEX idx_orders_state_expires  ON orders (state, expires_at);
CREATE INDEX idx_orders_state_releasable ON orders (state, releasable_at);

CREATE TABLE ledger_entries (
    id               BIGSERIAL PRIMARY KEY,
    order_id         UUID NOT NULL REFERENCES orders(id),
    entry_type       VARCHAR(20) NOT NULL CHECK (entry_type IN ('PAYMENT_RECEIVED','PAYOUT','FEE','REFUND')),
    amount_kobo      BIGINT NOT NULL,                          -- signed; the only money column allowed below 0
    idempotency_key  VARCHAR(80) NOT NULL UNIQUE,              -- order_id || ':' || entry_type
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ledger_sign_by_type CHECK (
        (entry_type = 'PAYMENT_RECEIVED' AND amount_kobo > 0) OR
        (entry_type IN ('PAYOUT','FEE','REFUND') AND amount_kobo < 0)),
    CONSTRAINT ledger_one_per_type UNIQUE (order_id, entry_type)
);
CREATE INDEX idx_ledger_order ON ledger_entries (order_id);

-- append-only: one shared function blocks UPDATE, DELETE and TRUNCATE on ledger_entries and audit_entries
CREATE FUNCTION forbid_append_only_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = 'P0001';
END; $$ LANGUAGE plpgsql;

CREATE TRIGGER ledger_no_update_delete
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_append_only_change();

CREATE TRIGGER ledger_no_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_append_only_change();

CREATE TABLE disputes (
    id                       UUID PRIMARY KEY,
    order_id                 UUID NOT NULL UNIQUE REFERENCES orders(id),
    reason                   VARCHAR(25) NOT NULL CHECK (reason IN
        ('NOT_DELIVERED_OR_DELAYED','NOT_AS_DESCRIBED','DAMAGED','OTHER')),
    note                     VARCHAR(1000),
    photo_urls               TEXT[] NOT NULL DEFAULT '{}' CHECK (cardinality(photo_urls) <= 5),
    status                   VARCHAR(20) NOT NULL DEFAULT 'OPEN'
                             CHECK (status IN ('OPEN','RESOLVED_REFUND','RESOLVED_RELEASE')),
    refund_transfer_reference VARCHAR(100),
    resolved_by              UUID REFERENCES admins(id),     -- Admin_Identity
    resolved_at              TIMESTAMPTZ,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT photos_unless_not_delivered CHECK (
        reason = 'NOT_DELIVERED_OR_DELAYED' OR cardinality(photo_urls) >= 1)
);
CREATE INDEX idx_disputes_status_created ON disputes (status, created_at);

CREATE TABLE audit_entries (
    id          BIGSERIAL PRIMARY KEY,
    order_id    UUID REFERENCES orders(id),                    -- NULL for unknown-reference webhooks
    action      VARCHAR(40) NOT NULL,
    actor_type  VARCHAR(10) NOT NULL CHECK (actor_type IN ('BUYER','SELLER','ADMIN','SYSTEM','WEBHOOK')),
    actor_id    VARCHAR(64),                                   -- seller id for SELLER; NULL for others
    admin_id    UUID REFERENCES admins(id),                    -- Admin_Identity, set exactly when actor_type = 'ADMIN'
    from_state  VARCHAR(12),
    to_state    VARCHAR(12),
    details     JSONB,                                         -- never holds PIN, ciphertext, key, token or secret
    dedupe_key  VARCHAR(120) UNIQUE,                           -- for "write once" rows (unknown ref, flagged payment)
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT audit_admin_identity CHECK ((actor_type = 'ADMIN') = (admin_id IS NOT NULL))
);
CREATE INDEX idx_audit_order ON audit_entries (order_id, created_at);

-- immutable: a rejected UPDATE, DELETE or TRUNCATE raises an error and leaves every row unchanged
CREATE TRIGGER audit_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_append_only_change();

CREATE TRIGGER audit_no_truncate
    BEFORE TRUNCATE ON audit_entries
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_append_only_change();
```

Notes on the schema:
- The migration creates seven tables: `admins`, `sellers`, `products`, `orders`, `ledger_entries`, `disputes`, `audit_entries` (1.1). `sellers` has no role column and no link to `admins` (1.12).
- `audit_entries` is append-only through the same trigger function as the ledger (1.11). Rows are only ever inserted. "Write once" rows (unknown webhook reference, flagged payment on an expired order) are inserted with `INSERT ... ON CONFLICT (dedupe_key) DO NOTHING`. That statement never updates a row, so the trigger is not involved, and a repeated event adds nothing. No code path issues `UPDATE` or `DELETE` on `audit_entries`.
- The `audit_admin_identity` check and the foreign key to `admins(id)` make it impossible to record an admin action with an id that is not an existing admin (16.18). `paid_out_by` and `resolved_by` carry the same foreign key.
- `payment_reference` is nullable because the reference is generated at the first payment initiation (17.5). `reference_once_paid` guarantees any order that reached `PAID` or beyond has one. PostgreSQL treats NULLs as distinct in a unique index, so many unpaid orders can have no reference.
- No `numeric`, `float`, or `double precision` column holds money (1.2).
- `ledger_entries.amount_kobo` is the only money column that may be negative (1.3).
- `product floor_not_above_asking` makes a failing insert or update leave the old row untouched, because the statement is rejected (1.4).
- Flyway validates checksums by default (`spring.flyway.validate-on-migrate=true`), so editing an applied file fails startup (1.9).
- The `ledger_one_per_type` constraint and `idempotency_key` overlap on purpose: the key is the contract in the requirements, and the composite constraint gives the same guarantee through a second path.

### JPA entities (outline)

- `Order`: maps the columns above; `@Version long version`; `Instant` for timestamps; money as `long`; no public setters for `state`, `pin*`, or `failedPinAttempts` (methods such as `changeState(OrderState, Permit)`, `sealPin(Sealed)`, `incrementFailedPinAttempts()`, `lockPin()`, `resetFailedPinAttempts()`).
- `OrderRepository`: `@Lock(PESSIMISTIC_WRITE) @Query("select o from Order o where o.id = :id") Optional<Order> findByIdForUpdate(UUID id)`; `findIdsOverdueDelivered(Instant now)`; `findIdsExpiredUnpaid(Instant now)`; `findByPaymentReference`; `findReleasableForQueue()`.
- `LedgerEntry`: immutable (`@Immutable`, no setters). `LedgerEntryRepository.insertIfAbsent` is a native `INSERT ... ON CONFLICT (idempotency_key) DO NOTHING`.
- `Admin` (`auth.entity`): `id`, `email`, `passwordHash`, `createdAt`. No relation to `Seller`. `AdminRepository.findById` is used only by the `ADMIN` branch of `PrincipalResolver`; `SellerRepository.findById` only by the `SELLER` branch.
- `Seller` has no role field.
- `Order` also maps `checkoutLink` and a nullable `paymentReference`. `paidOutBy` is a `UUID` that holds `admins.id`.
- `AuditEntry`: `@Immutable`, no setters, no `merge`. `AuditService` writes through `AuditEntryRepository.insert(...)` (a native `INSERT`) and `insertOnce(dedupeKey, ...)` (`INSERT ... ON CONFLICT (dedupe_key) DO NOTHING`, returns whether a row was written). There is no update or delete method on the repository interface, and the repository extends `Repository`, not `JpaRepository`, so none can be added by accident. `Actor.admin(UUID adminId)` fills `admin_id`; every other actor type leaves it null.
- `Dispute` uses `@JdbcTypeCode(SqlTypes.ARRAY) List<String> photoUrls`; `resolvedBy` holds `admins.id`.
- `Product` exposes `floorPriceKobo` only to seller-facing code. Public DTOs are separate records with no such field, so a floor price can never be serialised by accident.

### Configuration and environment variables (`.env.example`, names only)

`DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`, `JWT_SECRET`, `FLW_SECRET_KEY`, `FLW_WEBHOOK_SECRET_HASH`, `FLW_BASE_URL`, `ORDER_EMAIL_DOMAIN`, `PIN_ENCRYPTION_KEY`, `FRONTEND_ORIGIN`, plus optional `BUYER_FEE_BPS`, `SELLER_FEE_BPS`, `MIN_FEE_KOBO`, `MAX_ORDER_KOBO`, `RELEASE_MAX_CONFIRMATION_REQUESTS`, `RELEASE_CONFIRMATION_INTERVAL`. The Dockerfile (`backend/kiosq/Dockerfile`, Render build context `backend/kiosq`) sets `-Xmx256m` style heap limits (`JAVA_TOOL_OPTIONS`) for the 512 MB host.

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system-essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

Reflection done before writing the list: the fee, total, payout and overflow criteria (2.3, 4.10, 12.10, 14.3 to 14.6, 14.9, 16.1, 16.9) collapse into Property 3. The ledger-entry-per-transition and held-balance criteria (4.1 to 4.3, 4.7 to 4.9, 16.6, 16.7) collapse into Property 5. Verification gate, amount mismatch and "ignore webhook body" (6.1 to 6.4, 6.9, 16.5) collapse into Property 7. Report validation and the photo rule (10.3, 10.4, 10.11) collapse into Property 16. Window-closed rules from 10.5 and 11.5 collapse into Property 17. Idempotent mark-paid and idempotent refund resolution (12.5, 12.6, 13.9, 13.10) are kept as one property over the "repeat the admin action" pattern (Property 22). The initiation criteria are split by what they test: pure conversion (Property 27), request contents (28), reference idempotency (29), failure rollback (30) and guards (31). Audit immutability and dedupe (1.11, 16.17) are one property (32), and the admin table and role criteria (1.12, 1.13, 16.18) are one property (33).

### Property 1: Transition table is the only authority

*For any* pair of order states (from, to), `OrderStateMachine.transition` succeeds if and only if the pair is in the allowed list, and *for any* sequence of 1 to 50 requested transitions starting at `CREATED`, every state reached was reached through an allowed edge and no accepted transition has `PAID_OUT`, `REFUNDED`, `CANCELLED`, or `EXPIRED` as its source.

**Validates: Requirements 3.1, 3.2, 3.3, 16.2, 16.3**

### Property 2: Transition bookkeeping

*For any* order and requested transition, a rejected request leaves the order, ledger rows, and audit rows identical (row counts and every column), and an accepted request writes exactly one audit row recording actor, previous state, new state, and a UTC timestamp.

**Validates: Requirements 3.2, 3.4, 16.2**

### Property 3: Fee calculation is exact, bounded and reconciles

*For any* item price (0 up to `Long.MAX_VALUE`) and any fee configuration (bps 0 to 10,000, minimum fee 0 to 1,000,000), `FeeCalculator.calculate` either rejects the input (seller fee above price, or arithmetic overflow) or returns non-negative amounts where: each fee equals `floor(price * bps / 10000)` computed with `BigInteger`, raised to the minimum fee when bps is above 0 and exactly 0 when bps is 0; `total = price + buyerFee`; `payout = price - sellerFee`; and `payout + sellerFee = price`.

**Validates: Requirements 2.3, 4.10, 12.10, 14.3, 14.4, 14.5, 14.6, 14.9, 16.1, 16.9**

### Property 4: Fee and price snapshots do not change

*For any* created order and any later change to fee configuration or product price, the order's stored item price, buyer fee, seller fee, and total are unchanged.

**Validates: Requirements 1.8, 14.7, 14.8**

### Property 5: Ledger matches order state

*For any* valid sequence of transitions from `CREATED` for any order amounts, the order's ledger entries are exactly: none in `CREATED`, `CANCELLED`, `EXPIRED`; one positive `PAYMENT_RECEIVED` equal to total in `PAID`, `DISPATCHED`, `DELIVERED`, `RELEASABLE`, `DISPUTED`; after `PAID_OUT` a `PAYOUT` equal to `-(price - sellerFee)` plus a `FEE` equal to `-(buyerFee + sellerFee)` only when that sum is above 0; after `REFUNDED` a `REFUND` equal to `-total`. The held balance (sum of amounts) equals total in the first group and 0 in `PAID_OUT` and `REFUNDED`, and received equals held plus paid out plus fees plus refunded.

**Validates: Requirements 4.1, 4.2, 4.3, 4.7, 4.8, 4.9, 16.6, 16.7**

### Property 6: Ledger append is idempotent

*For any* order and ledger entry type, appending the same entry N times (N from 1 to 10) leaves exactly one row, equal to the first, and no error.

**Validates: Requirements 4.4, 4.5**

### Property 7: Payment is accepted only on an exact verified match

*For any* `CREATED` order and any `VerifyResult` (status, amount in kobo, currency, reference), the order becomes `PAID` with exactly one `PAYMENT_RECEIVED` entry if and only if status is successful, amount equals the order total exactly, currency is `NGN`, and reference equals the order's payment reference; otherwise the order stays `CREATED` with no ledger entry. This holds regardless of any amount or status in the webhook body, including a difference of 1 kobo.

**Validates: Requirements 6.1, 6.2, 6.3, 6.4, 6.9, 16.5**

### Property 8: Payment confirmation and webhooks are idempotent

*For any* paid-confirmation input (webhook payload or order-page confirmation) applied N times (N from 1 to 10, including concurrent application), the order, ledger rows, audit rows, and stored PIN columns after N applications equal those after the first application.

**Validates: Requirements 6.7, 7.4, 7.7, 16.4**

### Property 9: Webhook signature gate

*For any* request whose `verif-hash` header is missing, empty, or not equal to the configured secret hash, the handler returns 401 in the error shape, makes no `FlutterwaveClient.verify` call, and changes no order or ledger row.

**Validates: Requirements 6.11, 7.1, 7.2**

### Property 10: PIN encryption round trip

*For any* 4-digit PIN from 0000 to 9999 and any order id, decrypting the value produced by `PinCrypto.encrypt` with the same key and order id returns the original PIN.

**Validates: Requirements 6.5, 15.14, 15.15**

### Property 11: Fresh IVs and tamper detection

*For any* PIN and key, two encryptions of the same PIN have different IVs and different ciphertext-plus-tag, and *for any* single-bit change to the ciphertext, IV, tag, or order id (associated data), decryption fails with `PinDecryptionException` and returns no plain text.

**Validates: Requirements 15.12, 15.13**

### Property 12: Key validation

*For any* byte array length and any non-base64 string, `PinEncryptionKeyProvider` accepts the value if and only if it is valid base64 that decodes to exactly 32 bytes, and its error message never contains the supplied value.

**Validates: Requirements 15.10, 15.11**

### Property 13: PIN attempt limit

*For any* sequence of 1 to 20 four-digit PIN attempts on a `DISPATCHED` order, the order moves to `DELIVERED` on the first correct attempt made before 5 wrong attempts; the order locks on exactly the fifth wrong attempt (not earlier, not later); after locking, every later attempt (including the correct PIN) returns `ORDER_LOCKED` and leaves the attempt count at 5; and each wrong attempt returns `5 - count` attempts left.

**Validates: Requirements 9.1, 9.2, 9.4, 9.5, 16.8**

### Property 14: Malformed PINs never change state

*For any* submitted string that is not exactly four characters from 0 to 9, PIN entry returns `VALIDATION_ERROR` and leaves the failed attempt count and order state unchanged.

**Validates: Requirements 9.3**

### Property 15: PIN secrecy

*For any* order with a stored PIN, no seller, admin, or public response DTO, audit row, or error message contains the plain PIN digits or the ciphertext, and the buyer's order view contains the PIN only when the presented token matches and the state is `PAID` or `DISPATCHED`; *for any* other token string the response is `FORBIDDEN` with no PIN digit.

**Validates: Requirements 9.9, 15.4, 15.5**

### Property 16: Issue report validation

*For any* report (reason, note, photo URL list), it is accepted if and only if the reason is one of the four allowed values, the note is at most 1,000 characters, there are at most 5 photo URLs and each is a valid URL, and either the reason is `NOT_DELIVERED_OR_DELAYED` or at least one photo is present; every rejected report creates no dispute and leaves the order unchanged.

**Validates: Requirements 10.3, 10.4, 10.11**

### Property 17: Inspection window boundary

*For any* delivered order with deadline D and any report time T, the report is accepted when T is not after D and rejected with `INSPECTION_WINDOW_CLOSED` when T is after D, with no dispute created and the order unchanged on rejection, including after the release job has run but before the order reaches `RELEASABLE`.

**Validates: Requirements 10.2, 10.5, 11.5**

### Property 18: Release decision

*For any* set of orders with mixed states, deadlines, confirmation counts, last-request times, and a current time, `ReleasePolicy.decide` returns `RELEASE` only for `DELIVERED` orders past their deadline that have reached the maximum number of requests with the interval passed; returns `REQUEST_CONFIRMATION` only for such overdue orders below the maximum whose interval has passed; and `NONE` for everything else, including every order in `DISPUTED` and every order whose window is still open.

**Validates: Requirements 10.10, 11.2, 11.3, 11.4**

### Property 19: Release job is idempotent

*For any* generated set of orders in mixed states with varying due times, running the release job twice in a row with no new data leaves the orders, ledger rows, audit rows, and confirmation counters after the second run identical to those after the first.

**Validates: Requirements 11.6, 16.10**

### Property 20: Unpaid orders expire

*For any* set of `CREATED` orders and current time, the release job moves exactly those orders created more than 30 minutes earlier to `EXPIRED` (actor `SYSTEM`) and leaves all others unchanged, with no ledger entries written.

**Validates: Requirements 11.7**

### Property 21: Payout queue content and order

*For any* set of orders in mixed states, the payout queue contains exactly the `RELEASABLE` orders, sorted by `releasable_at` with the oldest first, and each item's payout equals `itemPrice - sellerFee`.

**Validates: Requirements 12.1, 12.10**

### Property 22: Admin actions are idempotent and conflict-safe

*For any* trimmed transfer reference of 1 to 100 characters, repeating mark-paid (or the same REFUND resolution) N times produces exactly one `PAYOUT` (or `REFUND`) entry and one audit row and returns the same result each time; repeating it with a different trimmed reference returns `TRANSFER_REFERENCE_CONFLICT` (or `DISPUTE_ALREADY_RESOLVED`) and leaves the stored reference unchanged; *for any* reference that is empty, whitespace only, or longer than 100 characters after trimming, the request is rejected with `VALIDATION_ERROR` and nothing changes.

**Validates: Requirements 12.4, 12.5, 12.6, 13.9, 13.10**

### Property 23: Error shape

*For any* `ErrorCode` and message produced by the handler (including validation, security, webhook and unexpected errors), the serialised body has exactly two top-level fields, `code` (non-empty, upper case) and `message` (non-empty), and never contains a stack trace, class name, SQL, or file path.

**Validates: Requirements 7.8, 15.1, 15.9**

### Property 24: Timestamps are ISO-8601 UTC

*For any* `Instant`, the JSON serialisation of every response timestamp ends with `Z`, parses back to the same instant, and is not numeric.

**Validates: Requirements 15.2**

### Property 25: Floor price never leaves the seller

*For any* product and order, the serialised public and buyer-facing DTOs (product, storefront, order creation, order view, error responses) contain no `floorPrice` field or value.

**Validates: Requirements 2.9, 15.3**

### Property 26: Client-supplied price, fee and state are ignored

*For any* order creation, payment initiation or action request body, query parameters or headers (other than the order token) that include extra `price`, `amount`, `fee`, `currency`, `reference`, `redirectUrl`, `email` or `state` values, the created or changed order, and the values sent to Flutterwave, are identical to those produced when those values are absent.

**Validates: Requirements 2.2, 3.9, 17.4, 17.16**

### Property 27: Kobo to naira round trip

*For any* non-negative `long` kobo amount (including 0, 1, 99, 100, 101 and the largest allowed total), `NairaAmount.fromKobo` yields digits of the form whole naira, a point and exactly two digits, and `NairaAmount.toKobo(new BigDecimal(digits))` returns the original kobo amount. Also, the Initiation_Request_Body written by `InitiationRequestBodyWriter` for that amount contains the `amount` member as a bare JSON number token (not quoted, no exponent) whose exact decimal digits equal `fromKobo`'s output, and converting that token back to kobo with integer arithmetic returns the original kobo amount. *For any* decimal with more than two fractional digits, a negative value, or a value above `Long.MAX_VALUE` kobo, `toKobo` rejects it.

**Validates: Requirements 16.13, 17.2, 17.18**

### Property 28: Initiation request carries only stored values

*For any* `CREATED` order (any item price and fee settings from Property 3's ranges), the single `initiatePayment` call recorded by the stub has: an amount whose number token in the recorded Initiation_Request_Body converts back to the order's stored `total_kobo` exactly, currency `NGN`, `tx_ref` equal to the order's stored Payment_Reference, the stored buyer name and phone, a redirect URL equal to `FRONTEND_ORIGIN/orders/{id}` without the order token, the customer email equal to `CustomerEmailAlias.forOrder(orderId, domain)`, and a recorded Initiation_Request_Body that contains no `payment_options` field.

**Validates: Requirements 5.8, 16.13, 16.14, 17.1, 17.2, 17.3, 17.4, 17.15**

### Property 29: Initiation is idempotent for the Payment_Reference

*For any* `CREATED` order initiated N times (N from 1 to 10, sequentially or concurrently), the order has exactly one Payment_Reference, every Flutterwave call used that reference, and the first initiation's reference is the one stored; the order state, ledger rows and all columns other than `payment_reference` and `checkout_link` are unchanged, and exactly one `PAYMENT_INITIATED` audit row exists.

**Validates: Requirements 16.15, 17.5, 17.6, 17.7, 17.12**

### Property 30: Failed initiation changes nothing

*For any* order and any stub failure kind (error, timeout, unparseable reply), initiation returns `PAYMENT_INITIATION_UNAVAILABLE`, and the order state, ledger rows, audit rows and Payment_Reference are identical to those before the request, with no retry inside the request.

**Validates: Requirements 16.16, 17.8**

### Property 31: Initiation guards block Flutterwave calls

*For any* order that is `EXPIRED`, or `CREATED` with an elapsed expiry time, any order in a state other than `CREATED` or `EXPIRED`, and any request with a missing or non-matching token, initiation returns `ORDER_EXPIRED`, `INVALID_TRANSITION` or `FORBIDDEN` respectively, the stub records no `initiatePayment` or `verify` call, and the order is unchanged. The response of any successful or failed initiation never contains the secret key, the raw Flutterwave body, the floor price or the PIN.

**Validates: Requirements 17.9, 17.10, 17.11, 17.13, 17.14**

### Property 32: Audit entries are immutable

*For any* generated `audit_entries` row, any `UPDATE` or `DELETE` statement against it fails with an error, and the table's row count and every column value are unchanged. *For any* "write once" audit event delivered N times with the same `dedupe_key`, exactly one row exists.

**Validates: Requirements 1.11, 16.17, 7.5, 7.6**

### Property 33: Admin identity and role resolution

*For any* JWT with a `sub` UUID and a role claim, the principal resolves only if the role is `SELLER` and the `sub` exists in `sellers`, or the role is `ADMIN` and the `sub` exists in `admins`; otherwise the request gets 401. *For any* SELLER principal, every admin endpoint returns 403 and changes nothing. *For any* payout, refund, dispute resolution or PIN unlock performed by an admin, the recorded Admin_Identity equals that admin's `admins.id`.

**Validates: Requirements 1.12, 1.13, 9.11, 12.3, 12.9, 13.5, 13.12, 16.18**

### Property 34: Customer email alias format and uniqueness

*For any* set of distinct order UUIDs (at least 500 generated orders) and any valid domain, `CustomerEmailAlias.forOrder` returns `order-{first 12 lowercase hex characters of the UUID without hyphens}@{domain}`, the result matches `^order-[0-9a-f]{12}@[a-z0-9.-]+$`, and the aliases of orders whose first 12 hex characters differ are pairwise distinct. *For any* client request carrying an `email` value, the alias sent to Flutterwave is unchanged. *For any* two order UUIDs with the same first 12 hex characters, the second order creation is rejected with `INTERNAL_ERROR` and creates no order.

**Validates: Requirements 16.19, 17.15, 17.16, 17.17**

### Property 35: Initiation reply validation

*For any* generated Flutterwave initiation reply, `InitiationReplyParser` returns the Checkout_Link if and only if the body is valid JSON, `status` equals `"success"`, and `data.link` is a non-blank string starting with `https://`. *For any* other reply (missing or different status, missing, null or blank `data.link`, non-https link, invalid JSON), initiation fails with `PAYMENT_INITIATION_UNAVAILABLE` and the order state, ledger rows and Payment_Reference are unchanged.

**Validates: Requirements 16.21, 17.18, 17.8**

### Property 36: PIN is bound to its order

*For any* PIN from 0000 to 9999 and any pair of different order ids, decrypting the Encrypted_Delivery_PIN (ciphertext, IV and tag) produced for order A with the PIN_Binding_Data of order B fails authentication and returns no plain text, while decrypting it with the binding data of order A returns the original PIN.

**Validates: Requirements 15.15, 15.16, 16.20**

## Error Handling

| Situation | Behaviour |
|---|---|
| Illegal transition, wrong state | `INVALID_TRANSITION` (409), nothing written |
| Two requests race on one order | Second waits on the row lock, sees the new state, gets `INVALID_TRANSITION`. If a version conflict still occurs: `CONFLICT` (409) |
| Flutterwave error, timeout (10 s), unparseable reply, non-kobo amount | `PaymentVerificationException`. Order and ledger unchanged. Order page: `PAYMENT_VERIFICATION_UNAVAILABLE` (503). Webhook: 503 and one audit row so Flutterwave retries or the buyer page confirms later |
| Verified result does not match | Order stays `CREATED`. Audit row with expected and reported values. `PAYMENT_NOT_CONFIRMED` |
| Webhook bad signature | 401 error shape, one audit row, no verify call |
| Webhook unknown reference, wrong event, repeat | 200, no state change, at most one audit row per reference |
| Webhook after expiry or cancel with a successful payment | 200, order unchanged, one flagged audit row for the founder to refund manually |
| Wrong PIN | `PIN_INCORRECT` (422) with attempts left in the message. The count is saved because the service returns an outcome instead of throwing |
| Locked order | `ORDER_LOCKED` (423 or 409). Admin unlock issues a new PIN |
| PIN decrypt authentication failure | `INTERNAL_ERROR`, generic message, independent audit row (`REQUIRES_NEW`), order unchanged |
| Ledger or audit write failure | Whole transaction rolls back, order keeps the previous state, caller gets an error |
| Release job fails on one order | Logged (order id only), skipped, retried next run |
| Notifier fails | Attempt recorded as failed and counted, loop continues |
| Startup misconfiguration | Startup fails and names the variable: `FLW_SECRET_KEY`, `FLW_WEBHOOK_SECRET_HASH` (prod), `PIN_ENCRYPTION_KEY`, invalid fee properties |
| Unexpected exception | `INTERNAL_ERROR`, generic message, details only in server log with secrets and PINs scrubbed |

Logging rule: log order ids and error codes. Never log PINs, ciphertext, the key, order tokens, Flutterwave keys, JWT secret, passwords, or full webhook bodies.

## Testing Strategy

PBT applies to the pure money and state logic (fees, transition table, ledger arithmetic, verification policy, PIN crypto and attempt counting, release policy, validation rules, error and timestamp serialisation). It does not apply to Flyway DDL, trigger behaviour, concurrency, CORS, startup wiring, or the real Flutterwave HTTP client. Those use example and integration tests.

### Tools

- JUnit 5 (Jupiter 5.12.2, Platform 1.12.2, as managed by Spring Boot 3.5.16) with Spring Boot Test.
- **jqwik 1.9.2** for property-based tests, added to the pom as a test dependency (see "Decision: Spring Boot 3.5.16, Java 21, JUnit 5, jqwik 1.9.2"). No property testing framework is built by hand.
- A permanent smoke test (`JqwikSmokeTest`, one `@Property` and one Jupiter `@Test`) fails the build if a dependency bump stops jqwik discovery.
- **Testcontainers (PostgreSQL)** for integration tests that need real row locks, triggers and constraints. These tests need Docker. If Docker is unavailable in a developer or CI environment, the same tests can point at a local Postgres through an environment variable. H2 is not used, because its locking and trigger behaviour differs from PostgreSQL.
- `StubFlutterwaveClient`, `StubNotifier`, and a controllable `Clock` (`MutableClock`) mean no test uses the network.
- `MockRestServiceServer` (or a local `HttpServer`) for `RealFlutterwaveClient` parsing, kobo conversion, and timeout behaviour.

### Property test rules

- Each property in "Correctness Properties" is implemented by exactly one jqwik `@Property` method.
- Iteration counts: `@Property(tries = 1000)` for money, state machine, ledger, PIN-attempt, release-policy, fee and kobo-to-naira properties (matches Requirement 16: at least 1,000). `tries = 1000` also for the PIN binding property (Property 36, Requirement 16.20). `tries = 500` for webhook idempotency, amount mismatch, release job idempotency, initiation idempotency and the email alias property (Property 34) (at least 500). Property 35 (reply validation) uses at least 500 generated replies. `tries = 100` is the minimum for every other property, including audit immutability (Requirement 16.17).
- Every property method carries a tag comment, for example:
  `// Feature: order-lifecycle-escrow, Property 3: Fee calculation is exact, bounded and reconciles`
- Generators: item price (`Arbitraries.longs().between(0, 5_000_000)` mixed with edge values `0, 1, 9_999, 10_000, 5_000_000, Long.MAX_VALUE - 1, Long.MAX_VALUE`), bps (`0..10_000`), min fee (`0..1_000_000`), all state pairs, sequences of 1 to 50 requested states, PIN attempt lists of 1 to 20 strings (mix of correct, wrong, malformed), and oracle checks done with `BigInteger` so the test does not reuse the production formula.
- Properties that touch order, ledger and audit rows (2, 5, 6, 8, 19, 20, 22, 29, 30, 31) run against an in-memory fake repository layer built from the same service classes, so 1,000 tries stay fast. The same scenarios have a smaller Testcontainers variant (a few examples) to check that the real SQL behaves like the fake.
- jqwik reports the seed and the shrunk failing input when a property fails. The build runs with `jqwik.database` enabled, so a failing seed is replayed automatically on the next run, and the failure message includes the seed (16.12). CI fails the build on any failed property.

### Unit and integration tests (examples, edge cases, integration)

| Area | Tests |
|---|---|
| Schema (Testcontainers) | Migration runs on an empty database and creates seven tables (`admins`, `sellers`, `products`, `orders`, `ledger_entries`, `disputes`, `audit_entries`). `sellers` has no role column and no foreign key to `admins`. Negative money rejected. `floor > asking` rejected and old row intact. Duplicate `payment_reference` and duplicate ledger key rejected. Ledger and audit `UPDATE`, `DELETE` and `TRUNCATE` raise errors and leave rows intact. `audit_entries.admin_id` pointing at a seller id is rejected by the foreign key. `failed_pin_attempts` outside 0 to 5 rejected. Changing an applied migration file fails Flyway validation. |
| Audit dedupe (Testcontainers) | `insertOnce` with the same `dedupe_key` twice writes one row and issues no `UPDATE`; a repository-interface test confirms no update or delete method exists. |
| Email alias | Alias for a known UUID equals the expected string; default domain `usekiosq.shop`; invalid `ORDER_EMAIL_DOMAIN` fails startup naming the variable; two orders with fixed UUIDs sharing the first 12 hex characters: the second creation fails with `INTERNAL_ERROR` and no row (Testcontainers, unique index). |
| Payment initiation | Happy path returns only `checkoutLink`. Repeat call returns the stored link with no second Flutterwave call. Expired order gives `ORDER_EXPIRED`, non-`CREATED` gives `INVALID_TRANSITION`, bad token gives `FORBIDDEN`; each with empty `initiateCalls()` and `verifyCalls()`. Failed, timed-out and unparseable initiation give `PAYMENT_INITIATION_UNAVAILABLE` and the rollback leaves `payment_reference` null. Two parallel first calls end with one reference. Response and logs never contain the secret key or raw Flutterwave body. |
| Real client initiation (local test server) | Request path `/v3/payments`, bearer header, JSON body fields (`tx_ref`, `amount` as a JSON number token such as `1500.50` and never a quoted string or exponent form, `currency`, `redirect_url`, `customer` with the email alias, and no `payment_options` key anywhere in the serialised body), parsing of the confirmed reply `{"status":"success","message":"Hosted Link","data":{"link":"https://checkout.flutterwave.com/v3/hosted/pay/<id>"}}`, rejection of non-https, blank or missing link and of any status other than `success`, 10 s ceiling. |
| Stub body recording | `initiateCalls()` returns the serialised Initiation_Request_Body; it has no `payment_options` field and its `amount` token is a number. |
| PIN binding | Encrypt for order A, copy the three PIN columns to order B: B's decrypt fails authentication, B stays unchanged, one audit row without PIN or key content. |
| Admin identity | Payout, refund, dispute resolution and PIN unlock store an existing `admins.id`. A SELLER JWT gets 403 on every admin path. A SELLER token whose `sub` is an admin id, and an ADMIN token whose `sub` is a seller id, both get 401. |
| Order creation | Valid request; each invalid field gives `VALIDATION_ERROR` naming the field; over limit gives `ORDER_LIMIT_EXCEEDED`; inactive product gives `PRODUCT_NOT_FOUND`; token hash stored and plain token returned once; audit row in the same transaction (fault injection rolls back both). |
| State machine integration | Two threads transition one order: exactly one wins, one audit row. Fault-injected ledger or audit failure rolls back the state. Source-scan test: nothing but `OrderStateMachine` calls `changeState`. |
| Payment | Order page triggers verification for a `CREATED` order. Stub with no configured reference gives unavailable. Timeout and unparseable replies leave the order unchanged. `PAYMENT_REFERENCE_IN_USE`. Fractional-kobo amount rejected. |
| Webhook | Valid first delivery, duplicate, unknown reference (one audit row after two deliveries), non-charge event, invalid JSON, flagged payment on an expired order (one audit row after two deliveries), 503 on verify failure. Two concurrent identical webhooks give one ledger row. |
| PIN | Admin unlock issues a new PIN and the old PIN fails. Ten parallel wrong attempts: exactly five are evaluated, order locked. Wrong seller gives `FORBIDDEN` with count unchanged. Wrong state gives `INVALID_TRANSITION`. Decrypt failure writes an independent audit row. |
| Buyer actions | Confirm goes to `RELEASABLE`. Report creates one dispute. Confirm and report race: one wins. Missing token gives `FORBIDDEN`. Return rules text is returned. Disputed order is absent from the payout queue and untouched by the release job. |
| Release job | Runs once on `ApplicationReadyEvent` (Spring context test with a clock set days ahead). One failing order does not stop the others and is retried. Stub notifier counts attempts, including failed ones. Actor is `SYSTEM`. |
| Admin | 401 without token, 403 with a seller token on every admin path. Mark-paid happy path, concurrent same reference gives one `PAYOUT`. Dispute list, filter validation, resolve refund and release, `NOT_FOUND`, audit content. |
| Security | CORS: allowed origin gets headers, other origin gets none. `.env.example` lists every variable name and no value. Startup fails with the right message when each required variable is missing in the `prod` profile. Log capture test shows no PIN, token or key. |
| Real Flutterwave client | Request URL and header, response parsing, naira to kobo conversion, 10 s read timeout, non-2xx handling (all against a local test server). |

### Out of scope for tests in this spec

Real Flutterwave network calls, real email, frontend, load tests.

## Decisions recorded

- Flutterwave v3 initiation: `amount` is a JSON number and the reply format is confirmed from Flutterwave's documentation (see "Payment initiation").
- PIN ciphertext is bound to its order through AES-GCM associated data (Requirements 15.15, 15.16, 16.20).
- Spring Boot 3.5.16 is used, even though it is the last free 3.5 patch (open-source support ended 30 June 2026). Moving to Boot 4 is a separate piece of work to revisit later.
- Steering files `tech.md` and `structure.md` were updated to match this design.

One note, not a blocker: the first implementation task should run one real Flutterwave sandbox initiation call as a smoke check of `RealFlutterwaveClient`.
