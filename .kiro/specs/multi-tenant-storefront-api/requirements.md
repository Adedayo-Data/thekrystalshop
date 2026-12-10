# Requirements Document

> **Draft, to be redone.** Written before the founder's v1.1 decisions. It conflicts with them on buyer email (now required), stock (now tracked), variants and delivery (now required), and browser CORS (replaced by server-to-server calls with a service key). Do not implement from this spec. It will be rewritten after the CI/CD work, using the steering files' "v1.1 changes" sections.

## Introduction

Kiosq today sells one product per link. This spec adds the backend for branded multi-tenant storefronts, served by a separate renderer on `{storeSlug}.usekiosq.shop` and on sellers' own domains. The backend gets store branding fields, product categories, public read endpoints, and a multi-item checkout that creates one escrow order. The renderer is not part of this spec.

In scope:
- Storefront profile and theme fields on the seller, with a seller write path and an admin approval path.
- `category` and `isVisibleOnStorefront` on products, settable through the existing seller product endpoints.
- `GET /api/v1/public/storefronts/{slugOrDomain}` and `GET .../products`.
- `POST /api/v1/public/storefronts/{slugOrDomain}/checkout` for 1 to 20 lines in one store.
- An `order_items` table so an order can hold several lines, plus line items on buyer and seller order views.
- Dynamic CORS for storefront origins, rate limits, security matchers.
- The contract file `docs/storefront-api-contract.md`.

Out of scope (unchanged): the escrow state machine, ledger rules, PIN generation and checks, the 24-hour inspection window, the release scheduler, the webhook, manual payouts. Carts that span several sellers. Stock or inventory tracking. Product slugs. Custom domain DNS automation and TLS (handled by the renderer host and manual concierge). Seller dashboard changes beyond the new profile fields.

## Assumptions

- The renderer is a separate deployment. It reads the public endpoints and calls checkout from the buyer's browser.
- The buyer order page stays on the main app origin (`FRONTEND_ORIGIN`). It already shows the unpaid order card, the PIN, and the milestones.
- Deviations from the original request, each deliberate and listed in design.md under "Decisions": no `buyerEmail`, no `stockQuantity`, no product `slug`, prices as `priceKobo`, `primaryTextColor` computed on read, checkout response carries `accessToken` and `receiptUrl` in addition to `paymentUrl` and `orderReference`.

## Glossary

- **Kiosq_API**: The Spring Boot backend under `/api/v1`.
- **Storefront**: A seller's public branded store, resolved by Store_Ref.
- **Store_Ref**: The `{slugOrDomain}` path value. A value containing a dot is a custom domain. Any other value is a store slug.
- **Store_Slug**: The seller's existing `store_slug`. Lowercase letters, digits and single hyphens, 1 to 60 characters, unique case-insensitively.
- **Reserved_Slug**: A slug no store may use: `admin`, `api`, `app`, `www`, `support`, `billing`, `kiosq`, `store`, plus the words already reserved by `SlugGenerator` (`login`, `signup`, `s`, `p`, `o`, `orders`, `terms`, `privacy`, `auth`, `stores`).
- **Custom_Domain**: A lowercase hostname a seller serves the store from, for example `shop.example.com`.
- **Enabled_Storefront**: A seller with `isStorefrontEnabled = true`.
- **Visible_Product**: A product with `active = true` and `isVisibleOnStorefront = true` that belongs to the seller.
- **Category**: A trimmed label of 1 to 40 characters on a product, compared case-insensitively.
- **Checkout_Line**: `{ productId, quantity }` in a checkout request.
- **Order_Item**: A stored line of an order: product id, product name, unit price in kobo, quantity, line total in kobo.
- **Item_Subtotal**: The sum of the Order_Item line totals. It is stored as `orders.item_price_kobo`.
- **Receipt_Link**: `{FRONTEND_ORIGIN}/orders/{orderId}#t={accessToken}`.
- **Max_Order_Kobo**: The configured order cap (`kiosq.fees.max-order-kobo`).
- **Storefront_Origin**: `https://{slug}.usekiosq.shop` for an Enabled_Storefront, or `https://{customDomain}` for one with a Custom_Domain.

## Requirements

### Requirement 1: Storefront profile fields

**User Story:** As a seller, I want to set my store's name, colours, banner and description, so that my storefront looks like my brand.

#### Acceptance Criteria

1. THE Kiosq_API SHALL store these new seller fields: `customDomain` (nullable), `isStorefrontEnabled` (default `false`), `theme` (default `"cozy"`), `primaryColor` (default `"#111827"`), `bannerUrl` (nullable), `storeDescription` (nullable). The existing `storeSlug` and `storeName` stay as they are.
2. WHEN a seller submits a theme, THE Kiosq_API SHALL accept only a value from the configured theme list (`kiosq.storefront.themes`, beta value `cozy`) and otherwise return HTTP 400 `VALIDATION_ERROR`.
3. WHEN a seller submits `primaryColor`, THE Kiosq_API SHALL accept only the form `#` plus six hex digits, store it in lowercase, and otherwise return HTTP 400 `VALIDATION_ERROR`.
4. THE Kiosq_API SHALL compute `primaryTextColor` from `primaryColor` and SHALL return `#ffffff` or `#000000`, whichever gives the higher WCAG contrast ratio against `primaryColor`. It SHALL NOT be stored or accepted from clients.
5. WHEN a seller submits `bannerUrl`, THE Kiosq_API SHALL accept only an `https://res.cloudinary.com/${CLOUDINARY_CLOUD_NAME}/image/upload/...` URL of at most 2048 characters, using the same validator as product images.
6. WHEN a seller submits `storeDescription`, THE Kiosq_API SHALL trim it and accept at most 500 characters. An empty value clears it.
7. THE Kiosq_API SHALL expose `GET /api/v1/seller/storefront` and `PUT /api/v1/seller/storefront` for the signed-in seller only. The seller id SHALL come from the JWT `sub`.
8. THE `PUT` body SHALL accept `storeSlug`, `theme`, `primaryColor`, `bannerUrl`, `storeDescription`. It SHALL NOT accept `customDomain` or `isStorefrontEnabled`.

### Requirement 2: Store slug rules

**User Story:** As a seller, I want a store address that is valid and unique, so that my subdomain works.

#### Acceptance Criteria

1. WHEN a slug is submitted, THE Kiosq_API SHALL lowercase and trim it, and accept it only if it matches `^[a-z0-9]+(-[a-z0-9]+)*$` and is 1 to 60 characters. Otherwise it SHALL return HTTP 400 `VALIDATION_ERROR`.
2. IF a submitted slug is a Reserved_Slug, THEN THE Kiosq_API SHALL return HTTP 400 `VALIDATION_ERROR` with the message "That store address is not available."
3. IF a submitted slug already belongs to another seller (case-insensitive), THEN THE Kiosq_API SHALL return HTTP 409 `CONFLICT`.
4. WHILE a seller's storefront is enabled, THE Kiosq_API SHALL reject a slug change from the seller with HTTP 409 `CONFLICT` ("Ask support to change the address of a live store."). An admin MAY change it.
5. THE database migration SHALL rename every existing slug that is now a Reserved_Slug by appending `-` and the first 6 hex characters of the seller id, so no stored slug is reserved.

### Requirement 3: Custom domain and approval (concierge)

**User Story:** As the founder, I want to approve storefronts and connect domains by hand, so that nobody goes live without a check.

#### Acceptance Criteria

1. THE Kiosq_API SHALL expose `PATCH /api/v1/admin/sellers/{sellerId}/storefront`, restricted to role ADMIN, accepting `isStorefrontEnabled`, `customDomain` and `storeSlug`.
2. WHEN `customDomain` is submitted, THE Kiosq_API SHALL lowercase and trim it and accept only a valid hostname: at most 253 characters, labels of 1 to 63 characters made of `a-z`, `0-9` and `-` that neither start nor end with `-`, at least one dot, and a final label of letters only. Otherwise it SHALL return HTTP 400 `VALIDATION_ERROR`.
3. THE Kiosq_API SHALL reject a Custom_Domain that equals or ends with `.usekiosq.shop`, or that is an IP address, with HTTP 400 `VALIDATION_ERROR`.
4. IF a Custom_Domain already belongs to another seller (case-insensitive), THEN THE Kiosq_API SHALL return HTTP 409 `CONFLICT`. An empty value clears the domain.
5. WHEN an admin changes any storefront field, THE Kiosq_API SHALL write an audit entry that names the seller and the fields changed, and SHALL NOT log buyer data.
6. A seller JWT SHALL NOT work on this path, and an admin JWT SHALL NOT work on the seller path.

### Requirement 4: Product categories and visibility

**User Story:** As a seller, I want to group products into categories and hide some from my storefront, so that the store is tidy without breaking my WhatsApp links.

#### Acceptance Criteria

1. THE Kiosq_API SHALL store `category` (nullable) and `isVisibleOnStorefront` (default `true`) on each product, and SHALL add both to the existing seller create and update product requests and to `SellerProductView`.
2. WHEN a category is submitted, THE Kiosq_API SHALL trim it, collapse inner whitespace to single spaces, and accept 1 to 40 characters. An empty or missing value stores no category. A longer value SHALL return HTTP 400 `VALIDATION_ERROR`.
3. WHEN `isVisibleOnStorefront` is omitted on create, THE Kiosq_API SHALL store `true`. WHEN it is omitted on update, THE Kiosq_API SHALL leave the stored value unchanged.
4. THE existing public product endpoint `GET /api/v1/products/{id}`, `POST /api/v1/orders`, and `GET /api/v1/stores/{ref}` SHALL behave as before for every product, including hidden ones.
5. THE migration SHALL leave every existing product with no category and `isVisibleOnStorefront = true`.

### Requirement 5: Resolve a storefront

**User Story:** As the storefront renderer, I want to load a store's branding by slug or domain, so that I can draw the page.

#### Acceptance Criteria

1. WHEN `GET /api/v1/public/storefronts/{slugOrDomain}` is called, THE Kiosq_API SHALL lowercase the value and treat it as a Custom_Domain if it contains a dot and as a Store_Slug otherwise.
2. WHEN it matches an Enabled_Storefront, THE Kiosq_API SHALL return HTTP 200 with `name`, `storeSlug`, `theme`, `primaryColor`, `primaryTextColor`, `bannerUrl`, `description`, `categories`. A null `bannerUrl` or `description` SHALL be omitted.
3. THE `categories` list SHALL hold the distinct categories of the store's Visible_Products, sorted case-insensitively, with the spelling of the earliest created product in each group.
4. IF no seller matches, or the match has `isStorefrontEnabled = false`, THEN THE Kiosq_API SHALL return HTTP 404 `NOT_FOUND` with an identical body for both cases.
5. THE response SHALL NOT contain the seller id, email, WhatsApp number, bank details, or any floor price.
6. THE Kiosq_API SHALL send `Cache-Control: public, max-age=60, stale-while-revalidate=300` on a 200 and `Cache-Control: no-store` on a 404.

### Requirement 6: List storefront products

**User Story:** As the storefront renderer, I want a filtered, paged product list, so that I can build the catalogue pages.

#### Acceptance Criteria

1. WHEN `GET /api/v1/public/storefronts/{slugOrDomain}/products` is called for an Enabled_Storefront, THE Kiosq_API SHALL return only that seller's Visible_Products, newest first, with ties broken by id descending.
2. EACH item SHALL carry `id`, `name`, `description`, `priceKobo`, `category`, `images`. `images` SHALL hold the product's image URL as a one-element list, or an empty list when the product has none. `description` and `category` SHALL be omitted when null.
3. THE Kiosq_API SHALL support `page` (0-based, default 0), `size` (default 24, maximum 50), `category`, and `search`. A `size` above 50 SHALL be capped to 50. A negative `page`, a `size` below 1, or a non-numeric value SHALL return HTTP 400 `VALIDATION_ERROR`.
4. WHEN `category` is given, THE Kiosq_API SHALL return only products whose category equals it, case-insensitively.
5. WHEN `search` is given, THE Kiosq_API SHALL return products whose name or description contains it, case-insensitively, after trimming. It SHALL treat `%`, `_` and `\` as ordinary characters, and SHALL accept at most 60 characters (longer returns HTTP 400 `VALIDATION_ERROR`). A blank value is ignored.
6. THE response SHALL carry `items`, `page`, `size`, `totalItems`, `totalPages`.
7. IF the store is missing or disabled, THEN THE Kiosq_API SHALL return HTTP 404 `NOT_FOUND`.
8. THE response SHALL NOT contain a floor price, a seller id, a stock count, or fee fields.
9. THE Kiosq_API SHALL apply the same `Cache-Control` rule as Requirement 5.6.

### Requirement 7: Multi-item checkout

**User Story:** As a buyer on a branded store, I want to pay for several items in one go, so that I do not pay and wait for each separately.

#### Acceptance Criteria

1. WHEN `POST /api/v1/public/storefronts/{slugOrDomain}/checkout` is called with `buyerName`, `buyerPhone`, `deliveryAddress` and `items`, THE Kiosq_API SHALL validate them as `POST /api/v1/orders` does: name 1 to 100 characters, address 1 to 300 characters, phone in the normalised Nigerian format. Failures return HTTP 400 `VALIDATION_ERROR`.
2. THE Kiosq_API SHALL require 1 to 20 Checkout_Lines. Each `quantity` SHALL be an integer from 1 to 10. A `productId` that appears twice SHALL return HTTP 400 `VALIDATION_ERROR`.
3. THE Kiosq_API SHALL NOT accept or store a buyer email. A `buyerEmail` field in the body SHALL be ignored.
4. IF the store is missing or disabled, THEN THE Kiosq_API SHALL return HTTP 404 `NOT_FOUND`.
5. IF any line names a product that does not exist, is inactive, is not visible on the storefront, or belongs to another seller, THEN THE Kiosq_API SHALL create nothing and return HTTP 422 `ITEM_UNAVAILABLE` with a message that names the product.
6. THE Kiosq_API SHALL read every unit price from the database. It SHALL ignore any price, fee, total or state in the request.
7. THE Kiosq_API SHALL compute each line total as unit price times quantity and the Item_Subtotal as their sum, using exact arithmetic. Overflow SHALL return HTTP 422 `ORDER_LIMIT_EXCEEDED`.
8. IF the Item_Subtotal exceeds Max_Order_Kobo, THEN THE Kiosq_API SHALL create nothing and return HTTP 422 `ORDER_LIMIT_EXCEEDED`.
9. THE Kiosq_API SHALL compute the buyer fee once, on the Item_Subtotal, with the existing `FeeCalculator` and fee configuration, and SHALL set `totalKobo = Item_Subtotal + buyerFee`.
10. THE Kiosq_API SHALL create exactly one order in state CREATED for the seller, with the generated access token (hashed), a 30-minute expiry, and one Order_Item per line that snapshots the product name and unit price. `orders.item_price_kobo` SHALL equal the Item_Subtotal.
11. THE Kiosq_API SHALL then initiate Flutterwave hosted checkout for that order with the existing logic: tx_ref `KQ-{uuid}`, the order total in naira, currency NGN, no `payment_options`, and the per-order alias email `order-{shortId}@usekiosq.shop`.
12. WHEN both steps succeed, THE Kiosq_API SHALL return HTTP 201 with `orderId`, `orderReference` (equal to `orderId`), `accessToken`, `paymentUrl`, `receiptUrl`, `totalKobo`, `expiresAt`.
13. IF Flutterwave initiation fails, THEN THE Kiosq_API SHALL return HTTP 503 `PAYMENT_INITIATION_UNAVAILABLE`. The unpaid order SHALL stay CREATED and expire on schedule, and the token SHALL NOT be returned.
14. THE order SHALL NOT be created in the same transaction as the Flutterwave call, so no database connection is held during the network call.
15. THE Kiosq_API SHALL NOT log the buyer's name, phone, address, the access token or the payment reference.

### Requirement 8: Escrow flow unchanged for multi-item orders

**User Story:** As the founder, I want multi-item orders to follow the same escrow rules, so that money stays correct.

#### Acceptance Criteria

1. THE Kiosq_API SHALL confirm payment, generate and encrypt the PIN, transition states, write ledger entries, auto-release, and pay out using the existing code and the order totals only.
2. FOR ANY order, THE sum of its Order_Item line totals SHALL equal `item_price_kobo`, and `total_kobo` SHALL equal `item_price_kobo + buyer_fee_kobo`.
3. THE ledger SHALL reconcile with order states exactly as before for multi-item orders: one PAYMENT_RECEIVED of `+totalKobo`, and on payout one PAYOUT of `-(item_price_kobo - seller_fee_kobo)` and one FEE.
4. THE migration SHALL give every existing order exactly one Order_Item (quantity 1, the order's `item_price_kobo`, the current product name), and `OrderService.create` SHALL write one Order_Item for single-product orders, so every order has at least one item.
5. `orders.product_id` SHALL hold the product of the first Checkout_Line, so existing code and queries that read it keep working.

### Requirement 9: Line items on order views

**User Story:** As a buyer or seller, I want to see what is in the order, so that I know what to deliver and receive.

#### Acceptance Criteria

1. THE buyer order view (`GET /api/v1/orders/{id}`) SHALL include `items`: `productId`, `name`, `quantity`, `unitPriceKobo`, `lineTotalKobo`. It SHALL still include `itemPriceKobo`, `buyerFeeKobo`, `totalKobo`.
2. THE seller order list and detail views SHALL include the same `items`.
3. THE seller paid-order email SHALL list each item name and quantity.
4. NO order view SHALL carry the floor price. The seller view SHALL NOT carry the PIN, access token or payment reference, as before.
5. THE `frontend/kiosq/src/types/api.ts` file SHALL gain the matching types.

### Requirement 10: Cross-origin access for storefront origins

**User Story:** As the renderer, I want the browser to be allowed to call checkout, so that buyers can order from my domain.

#### Acceptance Criteria

1. THE Kiosq_API SHALL allow cross-origin requests on `/api/v1/public/storefronts/**` only from `FRONTEND_ORIGIN` and from a Storefront_Origin of an Enabled_Storefront. It SHALL NOT use a wildcard, and SHALL NOT allow credentials.
2. FOR EVERY other path, CORS SHALL stay restricted to `FRONTEND_ORIGIN` as before.
3. THE Kiosq_API SHALL allow methods GET, POST, OPTIONS and headers Content-Type on these paths. It SHALL NOT allow `X-Order-Token` or `Authorization` there.
4. THE Kiosq_API SHALL cache origin lookups for at most 60 seconds, so a preflight does not query the database every time.
5. WHEN a seller is disabled or changes domain, THE old origin SHALL stop being allowed within 60 seconds.

### Requirement 11: Security and abuse limits

**User Story:** As the founder, I want the new public paths protected, so that they cannot be abused.

#### Acceptance Criteria

1. THE Kiosq_API SHALL permit without authentication only `GET /api/v1/public/storefronts/*`, `GET /api/v1/public/storefronts/*/products` and `POST /api/v1/public/storefronts/*/checkout`. Every other `/api/v1/public/**` path SHALL stay denied.
2. THE Kiosq_API SHALL rate-limit by client IP, using the existing trusted-proxy rules and returning 429 `RATE_LIMITED` with `Retry-After`: GET storefront paths at 300 per minute, checkout at 20 per minute. Both limits SHALL be configuration (`kiosq.ratelimit.*`), validated at startup, and listed in `.env.example` where they read env vars.
3. THE Kiosq_API SHALL validate `slugOrDomain` as at most 253 characters of `a-z`, `0-9`, `-`, `.` after lowercasing. Anything else SHALL return HTTP 404 `NOT_FOUND`, with no database query.
4. THE Kiosq_API SHALL use parameterised queries only for every lookup and filter.
5. THE new error code `ITEM_UNAVAILABLE` SHALL be added to `ErrorCode` with HTTP 422 and a default message. All errors SHALL keep the shape `{ "code", "message" }`.

### Requirement 12: API contract document

**User Story:** As the renderer's developer, I want one exact contract, so that I can build against it without reading Java.

#### Acceptance Criteria

1. THE repository SHALL contain `docs/storefront-api-contract.md` with, for each of the three public endpoints, the path, query parameters, request body, response body, status codes, headers, and a JSON example.
2. THE document SHALL give TypeScript types for every request and response, where kobo values are integer `number`, timestamps are ISO-8601 UTC strings, and fields omitted when null are optional.
3. THE document SHALL describe the checkout hand-off to the buyer order page and say that the access token must never be placed in a query string or sent to a third party.
4. THE document SHALL list every error code each endpoint can return.
