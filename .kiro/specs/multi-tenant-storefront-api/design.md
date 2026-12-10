# Design Document

## Overview

Storefronts are a read layer plus one new write path (multi-item checkout) on top of the existing escrow engine. The escrow engine itself does not change. An order still has one seller, one total, one payment reference, one PIN. The only structural change is that an order can now own several lines.

### What already exists and how this spec uses it

| Existing piece | Use in this spec |
|---|---|
| `sellers.store_slug` (V4, unique on `lower()`, trigger-generated, 1 to 60 chars) | Becomes the subdomain. Reserved list extended, rules added. |
| `SlugGenerator.isReserved` | Single source of truth for reserved words. Extended with `www`, `billing`, `store`. |
| `StorefrontController` at `GET /api/v1/stores/{ref}` | Untouched. It serves the in-app `/s/<slug>` page. |
| `Product` (single `image_url`, `asking_price_kobo`, `active`) | Gains `category`, `is_visible_on_storefront`. Max 20 products per seller still applies. |
| `OrderService.create`, `FeeCalculator`, `FeeProperties` | Fee maths and cap are reused as they are. |
| `PaymentInitiationService`, `FlutterwaveClient`, `CustomerEmailAlias` | Reused. Initiation gets an internal entry point that skips the token check. |
| `PaymentConfirmationService`, webhook, `OrderStateMachine`, `LedgerService`, `ReleaseJob` | Not modified. They read only the order total. |
| `SecurityConfig`, `CorsConfig`, `RateLimitService`, `ErrorCode` | Extended with new matchers, a dynamic CORS source, two rate rules, one error code. |
| `CloudinaryImageUrlValidator` | Reused for `bannerUrl`. |

### Decisions

| # | Decision | Why | Not chosen |
|---|---|---|---|
| D1 | One order per checkout, one store per checkout. | Escrow, ledger and payout are per seller and per order. `payment_reference` is unique per order. The store in the path fixes the seller, so no payment group is needed. | A cart across sellers: needs a parent payment entity and a split ledger. |
| D2 | New `order_items` table. `orders.product_id` keeps the first line's product. | Existing queries, the seller email and views read `product_id`. Making it nullable would touch all of them. | Dropping `product_id`. |
| D3 | `orders.item_price_kobo` = sum of line totals. | `FeeCalculator`, the CHECK `total = price + buyer_fee`, the ledger and payouts all keep working unchanged. | Per-item fees. The minimum fee would repeat per line. |
| D4 | The order cap (`maxOrderKobo`) applies to the Item_Subtotal. | The cap protects against large escrow exposure per order. A per-line cap would let 20 lines pass. Single-item behaviour is identical. | Per-line cap. |
| D5 | No `buyerEmail`. | `tech.md`: buyers are not asked for an email. The Flutterwave customer email is the per-order alias. Storing a personal email adds data we do not need. A sent `buyerEmail` is ignored. | Accepting and storing it. |
| D6 | No `stockQuantity`, no stock validation. | There is no stock column. `product.md` copy rules forbid stock counts. Real inventory needs decrement, restore on expiry, and locking. "Stock availability" is checked as: the product exists, is active, is visible, and belongs to this store. | Optional nullable stock column. Easy to add later in a separate spec. |
| D7 | No product `slug`. Products are addressed by `id`. | No slug column exists. A slug needs per-seller uniqueness and a backfill. The renderer can use `/{id}` URLs. | Adding `products.slug`. |
| D8 | Price field is `priceKobo` (integer). | Money rule: integer kobo everywhere, naira only in the UI. | `price` as naira or a decimal. |
| D9 | `primaryTextColor` is computed on read from `primaryColor`, not stored. | A stored derived value can drift. The function is pure and cheap. | A column. |
| D10 | `images` is an array holding the one `image_url`. | The contract can take multiple images later without a breaking change. | Adding an images table now. |
| D11 | Checkout returns `accessToken` and `receiptUrl` as well as `paymentUrl` and `orderReference`. `orderReference` is the order id. | The buyer token is returned once at creation (`security.md`). The renderer runs on another origin, so the token would not reach the order page on the main app. See "Buyer hand-off" below. | Returning only `paymentUrl`: the buyer could not later open the PIN. |
| D12 | The renderer sends buyers to `receiptUrl` first, not straight to `paymentUrl`. | After payment, Flutterwave returns the buyer to the main app order page. The token must already be in that origin's localStorage. Phone recovery is blocked once the order is PAID, so a missing token would lock the buyer out of the PIN. | Putting the token in the Flutterwave redirect URL: `security.md` forbids sending it to third parties. |
| D13 | Seller may edit branding. Only an admin sets `customDomain` and `isStorefrontEnabled`. | Manual concierge approval. Admin checks DNS and brand before going live, which also stops a seller squatting on a domain they do not own. | Self-serve domain connect. |
| D14 | A seller cannot change the slug while the store is enabled. | The slug is the subdomain and is in shared links. | Free changes at any time. |
| D15 | List filtering and paging run in memory over the seller's Visible_Products. | A seller has at most 20 products. One simple indexed query, no LIKE escaping risk, trivially correct. The bound is documented. If the limit is raised a lot, move to SQL. | SQL LIKE with ESCAPE and count query. |
| D16 | Dynamic CORS only under `/api/v1/public/storefronts/**`, no credentials, no `X-Order-Token`. | Storefront origins are not known at deploy time (custom domains). Those endpoints are public data plus an unauthenticated POST. The rest of the API stays locked to `FRONTEND_ORIGIN`. | A wildcard origin. |
| D17 | New feature package `com.kiosq.storefront`. | The code spans product, seller and order. A new package avoids circular feature dependencies. `structure.md` gets one line. | Spreading it across `product`. |

### Buyer hand-off (checkout)

```
Renderer (buyer's browser)            Kiosq_API                          Main app (FRONTEND_ORIGIN)       Flutterwave
        | POST .../checkout --------->|                                        |                              |
        |                             | tx1: validate, price, create order     |                              |
        |                             |      + order_items (CREATED)           |                              |
        |                             | call Flutterwave initiate  ----------------------------------------->|
        |<-- 201 {orderId, accessToken, paymentUrl, receiptUrl, ...}           |                              |
        | location = receiptUrl (…/orders/{id}#t=token) ---------------------->|                              |
        |                             |                                        | stores token, strips fragment |
        |                             |                                        | UnpaidOrderCard "Pay now" ---->| (paymentUrl from POST /pay,
        |                             |                                        |                               |  idempotent, same link)
        |                             |                                        |<-- redirect back to /orders/{id}
        |                             |<-- GET /orders/{id} (confirms payment, order page, PIN) --------------|
```

The fragment is never sent to a server. `paymentUrl` is in the response for renderers that prefer it, but the contract tells them not to use it before the hand-off.

## Architecture

New and changed packages (root `com.kiosq`):

```
storefront/
  controller/  PublicStorefrontController      (GET store, GET products, POST checkout)
               SellerStorefrontController      (GET/PUT /api/v1/seller/storefront)
               AdminStorefrontController       (PATCH /api/v1/admin/sellers/{id}/storefront)
  service/     StorefrontResolver              (Store_Ref -> enabled Seller, or NOT_FOUND)
               StorefrontQueryService          (branding, categories, filtered page)
               StorefrontProfileService        (seller and admin writes, audit)
               StorefrontCheckoutService       (validate, price, create order + items, initiate payment)
               StorefrontInput                 (slug, domain, colour, theme, category, description rules)
               ContrastColor                   (pure function)
               StorefrontOriginPolicy          (is this Origin allowed? 60 s cache)
  dto/         StorefrontView, StorefrontProductView, StorefrontProductPage,
               StorefrontCheckoutRequest, CheckoutLineRequest, StorefrontCheckoutResponse,
               StorefrontProfile, StorefrontProfileUpdate, AdminStorefrontUpdate
order/
  entity/      OrderItem                       (new)
  repository/  OrderItemRepository             (new)
common/        SecurityConfig, CorsConfig, ErrorCode, RateLimit*, SlugGenerator (small changes)
product/       Product, ProductRepository, SellerProductService, ProductInputValidator, SellerProductView (category, visibility)
payment/       PaymentInitiationService        (extract initiateForOrder)
notify/        SellerPaymentNotifier           (list items)
```

Flow for checkout, in order:

1. `StorefrontResolver` finds the Enabled_Storefront, else 404.
2. `StorefrontCheckoutService.checkout` validates input (not transactional).
3. `TransactionTemplate` tx1: load all product rows by id for this seller (`findAllById` filtered in memory), check active and visible, compute lines and subtotal, check the cap, compute fees, create the order and items, write the CREATED audit entry. Commit.
4. Outside any transaction: `PaymentInitiationService.initiateForOrder(orderId)`. It takes the row lock, writes `payment_reference` and the checkout link, and calls Flutterwave, exactly as `initiate` does after its token check.
5. Build the response.

## Components and Interfaces

### 1. `StorefrontInput` (`storefront.service`)

Pure, static, unit and property tested.

- `normalizeSlug(String) -> String`: trim, lowercase.
- `validateSlug(String)`: regex `^[a-z0-9]+(-[a-z0-9]+)*$`, length 1 to 60, not `SlugGenerator.isReserved`. Throws `ApiException(VALIDATION_ERROR)`.
- `validateCustomDomain(String)`: described in requirement 3.2 and 3.3. Rejects IP literals, `usekiosq.shop` and its subdomains.
- `normalizeColor(String)`: `^#[0-9a-fA-F]{6}$`, returns lowercase.
- `validateTheme(String, Set<String> allowed)`.
- `normalizeCategory(String) -> Optional<String>`: trim, collapse whitespace, empty means none, longer than 40 throws.
- `normalizeDescription(String)`: trim, empty means null, longer than 500 throws.
- `parseStoreRef(String) -> StoreRef`: lowercase; reject if longer than 253 or any char outside `[a-z0-9.-]`; `Domain` if it contains a dot, else `Slug`.

### 2. `ContrastColor`

```java
static String textColorFor(String hex6)   // "#ffffff" or "#000000"
// L = 0.2126 R + 0.7152 G + 0.0722 B, channels linearised: c <= 0.04045 ? c/12.92 : ((c+0.055)/1.055)^2.4
// contrastWhite = 1.05 / (L + 0.05);  contrastBlack = (L + 0.05) / 0.05
// white if contrastWhite >= contrastBlack else black
```

### 3. `StorefrontResolver`

```java
Seller resolveEnabled(String rawRef)   // 404 NOT_FOUND for malformed, unknown or disabled (same body)
```

Uses `SellerRepository.findByStoreSlugLower` or the new `findByCustomDomainLower`, then checks `isStorefrontEnabled`.

### 4. `StorefrontQueryService`

- `StorefrontView branding(Seller s)`: fields from Requirement 5, `categories` from the seller's Visible_Products.
- `StorefrontProductPage products(Seller s, String category, String search, int page, int size)`: loads `ProductRepository.findVisibleBySellerId(sellerId)` (active and visible, newest first, id desc), filters in memory, pages, maps to `StorefrontProductView`. The mapping function takes only public fields, so the floor price cannot leak by accident.

### 5. `StorefrontCheckoutService`

```java
StorefrontCheckoutResponse checkout(String storeRef, StorefrontCheckoutRequest req)
```

Money steps use `Math.multiplyExact` and `Math.addExact`. Quantity is at most 10 and the unit price is at most `maxOrderKobo` per product (product creation rejects above the cap), but the code still guards overflow and reports `ORDER_LIMIT_EXCEEDED`.

```
subtotal = sum(unit_i * qty_i)
if subtotal > feeProperties.getMaxOrderKobo() -> ORDER_LIMIT_EXCEEDED
fees = FeeCalculator.calculate(subtotal, feeProperties.toFeeConfig())
order = new Order(id, firstLine.productId, seller.id, fees.itemPrice(), fees.buyerFee(), fees.sellerFee(), fees.total(), ...)
items = lines.map(l -> new OrderItem(order.id, l.productId, l.name, l.unitPrice, l.qty, l.unitPrice*l.qty))
```

`receiptUrl = frontendOrigin + "/orders/" + id + "#t=" + token`. The token and the receipt URL are built in memory and never logged.

### 6. `PaymentInitiationService` change

Extract the part after the token check into `initiateForOrder(UUID orderId)` (same lock, expiry check, idempotent link reuse, audit, Flutterwave call). `initiate(orderId, token)` becomes: check token, then delegate. No behaviour change for `POST /orders/{id}/pay`.

### 7. `StorefrontProfileService`

- `get(sellerId)`, `update(sellerId, StorefrontProfileUpdate)`: validation per Requirement 1 and 2, slug uniqueness (the `uq_sellers_store_slug` unique index is the final guard, `DataIntegrityViolationException` maps to `CONFLICT`), the live-store slug rule.
- `adminUpdate(sellerId, adminId, AdminStorefrontUpdate)`: sets `isStorefrontEnabled`, `customDomain`, `storeSlug`. Writes an audit entry (`STOREFRONT_UPDATED`, field names only).
- Audit entries today need an order id (`audit_entries.order_id` is nullable, so a null is allowed). Verify in the task that `AuditService` accepts a null order id for this action, and add an overload if not.

### 8. `StorefrontOriginPolicy` and CORS

`CorsConfigurationSource` wrapper bean:

- Request path starts with `/api/v1/public/storefronts/`: build a config with methods GET, POST, OPTIONS, allowed header `Content-Type`, `allowCredentials=false`, `maxAge=3600`, and allowed origin set to the request `Origin` only if `StorefrontOriginPolicy.isAllowed(origin)`, else no origin (browser blocks).
- Any other path: delegate to the existing `CorsConfig` source.

`isAllowed(origin)`:
1. equals `FRONTEND_ORIGIN` or an entry in `kiosq.storefront.extra-origins` (local development only, blank by default): yes.
2. Parse. Scheme must be `https`. No port, path or user info.
3. Host `{label}.{base-domain}` with `label` a valid slug: yes if an Enabled_Storefront has that slug.
4. Otherwise yes if an Enabled_Storefront has that custom domain.
5. Results cached in a bounded map (1000 entries, 60 s).

### 9. Security and rate limits

`SecurityConfig` adds, before `denyAll`:

```java
.requestMatchers(HttpMethod.GET,  "/api/v1/public/storefronts/*", "/api/v1/public/storefronts/*/products").permitAll()
.requestMatchers(HttpMethod.POST, "/api/v1/public/storefronts/*/checkout").permitAll()
```

`*` matches one segment and a dot is allowed inside it. A test must call each path with a dotted domain.

`RateLimitService.defaultRules` adds `storefront-read` (GET under `/api/v1/public/storefronts/`, 300 per minute per IP) and `storefront-checkout` (POST, 20 per minute per IP). Properties: `kiosq.ratelimit.storefront-read.*` and `kiosq.ratelimit.storefront-checkout.*`, with the same validation as the other rules.

Known limitation: if the renderer calls the API from its server instead of the buyer's browser, every buyer shares the renderer's IP bucket. The contract tells the renderer to call checkout from the browser and to cache GETs.

### 10. Seller and product changes

- `Product`: `category`, `visibleOnStorefront`. `ProductRepository.findVisibleBySellerId`.
- `SellerProductService` create and update accept `category` and `isVisibleOnStorefront` (update leaves them unchanged when absent). `ProductInputValidator` normalises the category.
- `SellerProductView` and `ValidatedProduct` gain the two fields. Old constructors stay so existing tests compile.

### 11. Order views

- `OrderItem` entity, immutable columns. `OrderItemRepository.findByOrderIdOrderById`.
- `OrderView` (buyer) and the seller order DTOs gain `items`. The old constructors stay.
- `OrderService.create` (single product) also inserts one `OrderItem`.

## Data Models

### Migration `V8__storefront_profile_and_catalog.sql`

```sql
ALTER TABLE sellers
    ADD COLUMN custom_domain          VARCHAR(253),
    ADD COLUMN is_storefront_enabled  BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN theme                  VARCHAR(30)  NOT NULL DEFAULT 'cozy',
    ADD COLUMN primary_color          CHAR(7)      NOT NULL DEFAULT '#111827',
    ADD COLUMN banner_url             VARCHAR(2048),
    ADD COLUMN store_description      VARCHAR(500);

ALTER TABLE sellers
    ADD CONSTRAINT seller_primary_color_hex CHECK (primary_color ~ '^#[0-9a-f]{6}$'),
    ADD CONSTRAINT seller_custom_domain_format CHECK (
        custom_domain IS NULL OR (custom_domain = lower(custom_domain) AND custom_domain ~ '^([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,}$')),
    ADD CONSTRAINT seller_theme_not_blank CHECK (length(theme) BETWEEN 1 AND 30);

CREATE UNIQUE INDEX uq_sellers_custom_domain ON sellers (lower(custom_domain)) WHERE custom_domain IS NOT NULL;

-- Slugs that are reserved now (www, billing, store were not in V4's list). Max length stays 60.
UPDATE sellers
   SET store_slug = left(store_slug, 53) || '-' || left(replace(id::text, '-', ''), 6)
 WHERE lower(store_slug) IN ('admin','app','api','www','support','billing','kiosq','store',
                             'login','signup','s','p','o','orders','terms','privacy','auth','stores');

ALTER TABLE products
    ADD COLUMN category                 VARCHAR(40),
    ADD COLUMN is_visible_on_storefront BOOLEAN NOT NULL DEFAULT TRUE,
    ADD CONSTRAINT product_category_length CHECK (category IS NULL OR length(category) BETWEEN 1 AND 40);

CREATE INDEX idx_products_storefront ON products (seller_id, created_at DESC, id DESC)
    WHERE active AND is_visible_on_storefront;
```

The existing slug unique index and CHECK stay. The migration is forward-only and does not touch applied migrations.

### Migration `V9__order_items.sql`

```sql
CREATE TABLE order_items (
    id               BIGSERIAL PRIMARY KEY,
    order_id         UUID         NOT NULL REFERENCES orders (id),
    product_id       UUID         NOT NULL REFERENCES products (id),
    product_name     VARCHAR(150) NOT NULL,
    unit_price_kobo  BIGINT       NOT NULL CHECK (unit_price_kobo >= 0),
    quantity         INTEGER      NOT NULL CHECK (quantity BETWEEN 1 AND 10),
    line_total_kobo  BIGINT       NOT NULL CHECK (line_total_kobo >= 0),
    CONSTRAINT order_item_line_total CHECK (line_total_kobo = unit_price_kobo * quantity),
    CONSTRAINT uq_order_items_order_product UNIQUE (order_id, product_id)
);
CREATE INDEX idx_order_items_order ON order_items (order_id);

-- Every existing order becomes one line of quantity 1.
INSERT INTO order_items (order_id, product_id, product_name, unit_price_kobo, quantity, line_total_kobo)
SELECT o.id, o.product_id, p.name, o.item_price_kobo, 1, o.item_price_kobo
  FROM orders o JOIN products p ON p.id = o.product_id;
```

A trigger that blocks updates and deletes on `order_items` (same function as the ledger, `forbid_append_only_change()`) makes the snapshot immutable. The sum of lines equals `orders.item_price_kobo` is enforced by the service and checked by an integration test, because a cross-table CHECK is not possible.

### Entity changes

`Seller`: `customDomain`, `storefrontEnabled`, `theme`, `primaryColor`, `bannerUrl`, `storeDescription`. `Product`: `category`, `visibleOnStorefront`. New `OrderItem`.

### Configuration

| Property | Env var | Default | Notes |
|---|---|---|---|
| `kiosq.storefront.base-domain` | `STOREFRONT_BASE_DOMAIN` | `usekiosq.shop` | Used to recognise `{slug}.base-domain` origins and to reject custom domains under it. |
| `kiosq.storefront.themes` | none | `cozy` | Comma list. Not secret. |
| `kiosq.storefront.extra-origins` | `STOREFRONT_DEV_ORIGINS` | blank | Local renderer origins. Production must be blank. |
| `kiosq.ratelimit.storefront-read.*`, `kiosq.ratelimit.storefront-checkout.*` | per existing pattern | 300/1m, 20/1m | Validated at startup. |

Every `${VAR}` used in `application.properties` is added to `.env.example` (the `EnvExampleTest` requires it). `ProdStartupValidationTest` gets a rule that `STOREFRONT_DEV_ORIGINS` is blank when the prod profile is active.

### API surface

| Method | Path | Auth |
|---|---|---|
| GET | `/api/v1/public/storefronts/{slugOrDomain}` | none |
| GET | `/api/v1/public/storefronts/{slugOrDomain}/products` | none |
| POST | `/api/v1/public/storefronts/{slugOrDomain}/checkout` | none |
| GET, PUT | `/api/v1/seller/storefront` | Seller JWT |
| PATCH | `/api/v1/admin/sellers/{sellerId}/storefront` | Admin JWT |

DTOs are given exactly in `docs/storefront-api-contract.md`.

## Correctness Properties

### Property 1: Checkout totals
For any list of 1 to 20 lines with unit prices and quantities 1 to 10, `itemPriceKobo` equals the sum of `unit * qty` (BigInteger oracle), the buyer fee equals `FeeCalculator(itemPrice)`, and `totalKobo = itemPriceKobo + buyerFeeKobo`. **Validates: Requirements 7.7, 7.9, 8.2**

### Property 2: Cap on the subtotal
For any lines, checkout is rejected with `ORDER_LIMIT_EXCEEDED` and persists no order and no items if and only if the subtotal exceeds Max_Order_Kobo or overflows. **Validates: Requirements 7.7, 7.8**

### Property 3: The client cannot choose money
For any request body with extra fields (`price`, `totalKobo`, `buyerFeeKobo`, `state`, `buyerEmail`), the stored amounts equal those computed from database prices. **Validates: Requirements 7.3, 7.6**

### Property 4: Items sum to the order
For every order created by checkout or by `POST /orders`, there is at least one Order_Item, and the sum of `line_total_kobo` equals `item_price_kobo`. **Validates: Requirements 8.2, 8.4, 8.5**

### Property 5: Ledger still reconciles
For any multi-item order driven through any legal path of the state machine, the ledger entries equal the existing expectations (held balance equals total in PAID to DISPUTED, zero otherwise). **Validates: Requirements 8.1, 8.3**

### Property 6: Store isolation
For any set of sellers and products, the products endpoint returns exactly the active, visible products of the resolved seller, and checkout accepts a line only if the product is in that set. **Validates: Requirements 5.1, 6.1, 7.5**

### Property 7: Disabled equals missing
For any Store_Ref that is unknown, malformed or disabled, the HTTP status and body are identical. **Validates: Requirements 5.4, 6.7, 7.4, 11.3**

### Property 8: Filters and paging
For any product set, category and search, the union of all pages equals the filtered set with no duplicates, in newest-first order with id tie-break. Category matching ignores case, search matches name or description ignoring case, and `%`, `_`, `\` match only themselves. **Validates: Requirements 6.1, 6.3, 6.4, 6.5, 6.6**

### Property 9: Public responses carry no secrets
For any store, serialised branding, product page and checkout responses contain no floor price, seller id, email, WhatsApp number, bank detail, stock field, PIN, or payment reference. **Validates: Requirements 5.5, 6.8, 9.4**

### Property 10: Contrast colour
For any valid hex colour, `textColorFor` returns `#000000` or `#ffffff`, and its contrast ratio is at least that of the other. **Validates: Requirements 1.4**

### Property 11: Slug validation
A string is accepted if and only if, after trim and lowercase, it matches the slug pattern, has 1 to 60 characters, and is not reserved. **Validates: Requirements 2.1, 2.2**

### Property 12: Hostname validation
A string is accepted as a custom domain if and only if it matches the hostname rules, is not an IP, and is not `usekiosq.shop` or below it, checked against an independent oracle. **Validates: Requirements 3.2, 3.3**

### Property 13: Category normalisation
For any input, `normalizeCategory` is idempotent, never returns more than 40 characters or leading, trailing or doubled spaces, and returns empty for blank input. **Validates: Requirements 4.2**

### Property 14: CORS origin policy
An origin is allowed on storefront paths if and only if it is `FRONTEND_ORIGIN`, or `https://{slug}.base-domain` for an enabled slug, or `https://{domain}` for an enabled custom domain. Any other origin, any non-https origin, and any origin with a port, path or user info is refused. **Validates: Requirements 10.1, 10.5**

### Property 15: Legacy paths unchanged
Hidden products stay available on `GET /products/{id}`, `GET /stores/{ref}` and `POST /orders`. **Validates: Requirements 4.4**

## Error Handling

| Situation | HTTP | Code |
|---|---|---|
| Bad body, bad slug, colour, domain, theme, category, paging, search | 400 | `VALIDATION_ERROR` |
| Store missing, disabled, or malformed ref | 404 | `NOT_FOUND` |
| Product missing, inactive, hidden, or from another seller | 422 | `ITEM_UNAVAILABLE` (new) |
| Subtotal above the cap or overflow | 422 | `ORDER_LIMIT_EXCEEDED` |
| Slug or domain already used, slug change on a live store | 409 | `CONFLICT` |
| Flutterwave initiation failed | 503 | `PAYMENT_INITIATION_UNAVAILABLE` |
| Rate limited | 429 | `RATE_LIMITED` (+ `Retry-After`) |
| Wrong role or token | 401 / 403 | `UNAUTHORIZED` / `FORBIDDEN` |

`ErrorCode.ITEM_UNAVAILABLE` needs a case in the exhaustive `ApiException.defaultMessage` switch. Messages are plain English and never contain personal data.

Double submit: two checkout posts create two CREATED orders. Only one can be paid and the other expires in 30 minutes. No idempotency key in this spec.

## Testing Strategy

- Unit and jqwik property tests (`*PropertyTest`) for Properties 1, 2, 8, 10 to 14. Independent BigInteger oracle for money, as in `FeeCalculatorPropertyTest`.
- Extend `OrderStateMachineLedgerPropertyTest` (Property 5) and `ResponseSecretsPropertyTest` (Property 9).
- Integration tests (`*IT`, need Docker) with `AbstractPostgresIT` and the stub Flutterwave client: `StorefrontReadIT`, `StorefrontCheckoutIT` (Properties 3, 4, 6, 7, 15, the 503 path leaves a CREATED order, the idempotent webhook confirm on a multi-item order, the dotted domain path variable), `MigrationV8V9IT` (backfill, reserved slug rename, constraints), `StorefrontCorsIT`, `StorefrontSecurityIT` (roles, matchers, rate limit 429).
- Existing tests must keep passing, including `EnvExampleTest`, `CorsPolicyTest` and `ProdStartupValidationTest`.
- Frontend: `pnpm lint` and `pnpm build` must pass after the `api.ts` type additions.
