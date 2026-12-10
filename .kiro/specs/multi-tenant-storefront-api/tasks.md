# Implementation Plan: Multi-Tenant Storefront API

## Overview

Adds storefront branding, product categories, public read endpoints and a multi-item checkout on top of the unchanged escrow engine. Work order: database, then pure helpers, then seller and product writes, then the public reads, then checkout, then cross-cutting security, then the contract and frontend types.

Conventions:
- Backend paths are relative to `backend/kiosq/src/main/java/com/kiosq/`, resources to `backend/kiosq/src/main/resources/`, tests to `backend/kiosq/src/test/java/com/kiosq/`.
- Money is `long` kobo. Use `Math.multiplyExact` and `Math.addExact`. Never float or double.
- Never edit an applied migration. New migrations are `V8` and `V9`.
- Existing tests keep passing. Keep old constructors of `OrderView`, `PublicProductView`, `SellerProductView`, `ValidatedProduct`. Every new `${VAR}` goes into `.env.example`.
- Property tests use jqwik with at least 100 tries, a `// Feature: multi-tenant-storefront-api, Property N: <title>` comment, and an independent oracle.
- Property sub-tasks are marked `*` (optional) in the Kiro convention, but Properties 1, 2, 4 and 5 touch money and should be run.
- `*IT` tests need Docker. Run unit tests with `./mvnw test`.
- Do not log buyer name, phone, address, access token, receipt URL or payment reference.

## Tasks

- [ ] 1. Database migrations
  - [ ] 1.1 Create `V8__storefront_profile_and_catalog.sql`
    - Seller columns, constraints, unique index on `lower(custom_domain)`, reserved-slug rename, product columns and the storefront index, exactly as in design.md.
    - _Requirements: 1.1, 2.5, 3.2, 4.1, 4.5_
  - [ ] 1.2 Create `V9__order_items.sql`
    - Table, constraints, backfill of one line per existing order, append-only trigger using `forbid_append_only_change()`.
    - _Requirements: 8.2, 8.4_
  - [ ]* 1.3 Write `schema/MigrationV8V9IT`
    - Backfill gives one item per existing order with the matching amount. Reserved slugs are renamed. Duplicate domain (different case) is rejected. Bad colour and bad domain are rejected. Update or delete on `order_items` is rejected.
    - _Requirements: 1.1, 2.5, 8.4_

- [ ] 2. Pure helpers
  - [ ] 2.1 Extend `common/SlugGenerator` reserved set with `www`, `billing`, `store`
    - _Requirements: 2.2_
  - [ ] 2.2 Create `storefront/service/StorefrontInput`
    - Slug, custom domain, colour, theme, category, description and `parseStoreRef` rules from design.md.
    - _Requirements: 1.2, 1.3, 1.6, 2.1, 2.2, 3.2, 3.3, 4.2, 11.3_
  - [ ] 2.3 Create `storefront/service/ContrastColor`
    - _Requirements: 1.4_
  - [ ]* 2.4 Property tests in `storefront/service/`
    - **Property 10: Contrast colour** `ContrastColorPropertyTest`. **Validates: Requirements 1.4**
    - **Property 11: Slug validation** `SlugRulesPropertyTest`. **Validates: Requirements 2.1, 2.2**
    - **Property 12: Hostname validation** `CustomDomainPropertyTest`. **Validates: Requirements 3.2, 3.3**
    - **Property 13: Category normalisation** `CategoryNormalizationPropertyTest`. **Validates: Requirements 4.2**

- [ ] 3. Entities, repositories, configuration
  - [ ] 3.1 Update `seller/entity/Seller` and `SellerRepository`
    - New fields with getters and the setters the services need. Add `findByCustomDomainLower`. Keep `findByStoreSlugLower`.
    - _Requirements: 1.1, 3.4, 5.1_
  - [ ] 3.2 Update `product/entity/Product` and `ProductRepository`
    - `category`, `visibleOnStorefront`. Add `findVisibleBySellerId` (active, visible, `created_at desc, id desc`).
    - _Requirements: 4.1, 6.1_
  - [ ] 3.3 Create `order/entity/OrderItem` and `order/repository/OrderItemRepository`
    - Columns not updatable. `findByOrderIdOrderById`, and a batch finder by order ids for list views.
    - _Requirements: 8.2, 9.1_
  - [ ] 3.4 Add `StorefrontProperties` (`kiosq.storefront.*`)
    - `base-domain`, `themes`, `extra-origins`. Validate at startup. Update `application.properties`, `application-local.properties`, `.env.example`. Add the prod rule to `ProdStartupValidationTest`.
    - _Requirements: 1.2, 10.1_
  - [ ] 3.5 Add `ErrorCode.ITEM_UNAVAILABLE` (422) and its `ApiException.defaultMessage` case
    - _Requirements: 11.5_

- [ ] 4. Checkpoint: migrations apply, app starts, existing tests pass.

- [ ] 5. Seller, admin and product writes
  - [ ] 5.1 Create `storefront/service/StorefrontProfileService` and DTOs
    - Seller get and update, admin update, slug uniqueness (`DataIntegrityViolationException` to `CONFLICT`), live-store slug rule, banner URL through `CloudinaryImageUrlValidator`.
    - _Requirements: 1.1 to 1.8, 2.3, 2.4, 3.1 to 3.5_
  - [ ] 5.2 Create `SellerStorefrontController` and `AdminStorefrontController`
    - Seller id from the JWT `sub`. Controllers stay thin.
    - _Requirements: 1.7, 1.8, 3.1, 3.6_
  - [ ] 5.3 Confirm `AuditService` accepts a null order id for `STOREFRONT_UPDATED`; add an overload if it does not
    - Details hold field names only.
    - _Requirements: 3.5_
  - [ ] 5.4 Update `SellerProductService`, `ProductInputValidator`, `SellerProductView`, `ValidatedProduct`
    - Create defaults visibility to true. Update keeps the stored value when the field is absent.
    - _Requirements: 4.1, 4.2, 4.3_
  - [ ]* 5.5 Write `StorefrontProfileIT` and `SellerProductCategoryIT`
    - Role separation (seller token on admin path and the reverse), reserved and taken slugs, live-store slug change, product defaults and partial update.
    - _Requirements: 1.7, 2.3, 2.4, 3.6, 4.3_

- [ ] 6. Public read endpoints
  - [ ] 6.1 Create `StorefrontResolver`
    - _Requirements: 5.1, 5.4, 11.3_
  - [ ] 6.2 Create `StorefrontQueryService` and view DTOs
    - Branding with computed `primaryTextColor` and `categories`. Product page with in-memory filter and paging over `findVisibleBySellerId`. Mapping uses an explicit field list, never the entity.
    - _Requirements: 5.2, 5.3, 5.5, 6.1 to 6.8_
  - [ ] 6.3 Create `PublicStorefrontController` (GET endpoints)
    - Parse paging with `VALIDATION_ERROR` on bad values. Set `Cache-Control` headers (200 and 404).
    - _Requirements: 5.6, 6.3, 6.9_
  - [ ] 6.4 Update `SecurityConfig` matchers for the three public paths
    - _Requirements: 11.1_
  - [ ]* 6.5 Property tests
    - **Property 6: Store isolation** `StorefrontIsolationPropertyTest`. **Validates: Requirements 5.1, 6.1, 7.5**
    - **Property 8: Filters and paging** `StorefrontPagingPropertyTest`. **Validates: Requirements 6.1, 6.3 to 6.6**
  - [ ]* 6.6 Write `StorefrontReadIT`
    - **Property 7: Disabled equals missing** (same status and body). Dotted domain as path variable. Hidden and inactive products absent. **Validates: Requirements 5.4, 6.7, 11.3**
    - **Property 15: Legacy paths unchanged** for hidden products. **Validates: Requirements 4.4**
  - [ ]* 6.7 Extend `ResponseSecretsPropertyTest`
    - **Property 9: Public responses carry no secrets.** **Validates: Requirements 5.5, 6.8, 9.4**

- [ ] 7. Multi-item checkout
  - [ ] 7.1 Extract `PaymentInitiationService.initiateForOrder(UUID)`
    - `initiate(orderId, token)` checks the token then delegates. Existing initiation tests must pass unchanged.
    - _Requirements: 7.11_
  - [ ] 7.2 Update `OrderService.create` to write one `OrderItem` per single-product order
    - _Requirements: 8.4_
  - [ ] 7.3 Create checkout DTOs and `StorefrontCheckoutService`
    - Input validation (counts, quantities, duplicates), ownership, active and visible checks, exact arithmetic, cap on subtotal, one fee on subtotal, order and items in one `TransactionTemplate`, Flutterwave call outside it, response with `receiptUrl`. A sent `buyerEmail` is ignored.
    - _Requirements: 7.1 to 7.15, 8.5_
  - [ ] 7.4 Add `POST .../checkout` to `PublicStorefrontController`
    - _Requirements: 7.1, 7.12_
  - [ ]* 7.5 Property tests
    - **Property 1: Checkout totals** `StorefrontCheckoutTotalsPropertyTest`. **Validates: Requirements 7.7, 7.9, 8.2**
    - **Property 2: Cap on the subtotal** `StorefrontCheckoutCapPropertyTest`. **Validates: Requirements 7.7, 7.8**
  - [ ]* 7.6 Extend `OrderStateMachineLedgerPropertyTest` for multi-item orders
    - **Property 5: Ledger still reconciles.** **Validates: Requirements 8.1, 8.3**
  - [ ]* 7.7 Write `StorefrontCheckoutIT`
    - **Property 3: The client cannot choose money.** **Validates: Requirements 7.3, 7.6**
    - **Property 4: Items sum to the order**, for checkout and single-product orders. **Validates: Requirements 8.2, 8.4, 8.5**
    - Flutterwave stub failure gives 503, a CREATED order remains, no token returned. Hidden, inactive and other-seller products give `ITEM_UNAVAILABLE` and create nothing. Webhook then verify on a multi-item order gives PAID with one PIN and one ledger row, and a second webhook changes nothing.
    - _Requirements: 7.5, 7.13, 8.1_

- [ ] 8. Order views and notification
  - [ ] 8.1 Add `items` to the buyer `OrderView` and to the seller order list and detail DTOs
    - Keep old constructors. No PIN, token or payment reference in seller views.
    - _Requirements: 9.1, 9.2, 9.4_
  - [ ] 8.2 Update `SellerPaymentNotifier` to list item names and quantities
    - _Requirements: 9.3_
  - [ ]* 8.3 Extend existing order view tests
    - _Requirements: 9.1, 9.2, 9.4_

- [ ] 9. Cross-origin access and rate limits
  - [ ] 9.1 Create `StorefrontOriginPolicy` (60 s bounded cache)
    - _Requirements: 10.1, 10.4, 10.5_
  - [ ] 9.2 Wrap the CORS source: dynamic config under `/api/v1/public/storefronts/**`, existing config elsewhere
    - No credentials, headers limited to `Content-Type`. `CorsPolicyTest` stays unchanged and green.
    - _Requirements: 10.1 to 10.3_
  - [ ] 9.3 Add rate rules `storefront-read` and `storefront-checkout` with properties, validation, `.env.example`
    - _Requirements: 11.2_
  - [ ]* 9.4 Tests
    - **Property 14: CORS origin policy** `StorefrontOriginPolicyPropertyTest`. **Validates: Requirements 10.1, 10.5**
    - `StorefrontCorsIT` (preflight for an enabled origin, refused for a disabled one, other paths unchanged) and `StorefrontSecurityIT` (matchers, other `/api/v1/public/**` denied, 429 with `Retry-After`).
    - _Requirements: 10.1 to 10.3, 11.1, 11.2_

- [ ] 10. Checkpoint: full `./mvnw test` green, `*IT` green with Docker.

- [ ] 11. Contract, frontend types, docs
  - [ ] 11.1 Verify `docs/storefront-api-contract.md` against the built endpoints
    - Run each example against the local app. Fix any difference in the doc or the code.
    - _Requirements: 12.1 to 12.4_
  - [ ] 11.2 Add types to `frontend/kiosq/src/types/api.ts`
    - Order item, `items` on buyer and seller order views, `SellerProduct` category and visibility, seller storefront profile. Run `pnpm lint` and `pnpm build` in `frontend/kiosq`.
    - _Requirements: 9.5_
  - [ ] 11.3 Check the main app order page for the hand-off
    - Open `/orders/{id}#t=...` for a CREATED order: token saved, fragment stripped, `UnpaidOrderCard` "Pay now" reaches the same Flutterwave link, order lines shown. Add the lines to the order page and the seller order screens.
    - _Requirements: 9.1, 9.2_
  - [ ] 11.4 Update `structure.md` (add `storefront` to the feature list), `security.md` (the new public paths and the dynamic CORS rule), and add a `docs/decisions.md` entry for decisions D1, D5, D6, D11, D12
    - _Requirements: 10.1, 11.1_

- [ ] 12. Final checkpoint: all tests green, manual end-to-end with the Flutterwave test keys: storefront read, checkout, receipt hand-off, payment, PIN, delivery.

## Notes

- Open points for the founder to confirm (the spec took the stated default): no `buyerEmail` (D5), no stock tracking (D6), no product slug (D7), the hand-off through `receiptUrl` (D12), the cap on the subtotal (D4), quantity limit of 10 per line and 20 lines.
- Task 11.4 edits steering and decision files. Do it only after the founder agrees with the decisions above.
- Beta limit on the free Render tier: the first call after idle is slow. The renderer should cache GET responses.

## Task Dependency Graph

```json
{
  "waves": [
    { "wave": 1, "tasks": ["1.1", "1.2", "2.1", "2.2", "2.3", "3.5"] },
    { "wave": 2, "tasks": ["1.3", "2.4", "3.1", "3.2", "3.3", "3.4"] },
    { "wave": 3, "tasks": ["4"] },
    { "wave": 4, "tasks": ["5.1", "5.3", "5.4", "6.1", "7.1", "7.2", "9.1", "9.3"] },
    { "wave": 5, "tasks": ["5.2", "5.5", "6.2", "7.3", "9.2"] },
    { "wave": 6, "tasks": ["6.3", "6.4", "8.1"] },
    { "wave": 7, "tasks": ["6.5", "6.6", "6.7", "7.4", "7.5", "8.2", "8.3", "9.4"] },
    { "wave": 8, "tasks": ["7.6", "7.7"] },
    { "wave": 9, "tasks": ["10"] },
    { "wave": 10, "tasks": ["11.1", "11.2", "11.3", "11.4"] },
    { "wave": 11, "tasks": ["12"] }
  ]
}
```
