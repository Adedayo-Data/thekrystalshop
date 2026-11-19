# Requirements Document

## Introduction

This spec adds the minimum needed to run the core MVP loop on top of the existing escrow core (spec `order-lifecycle-escrow`): a merchant signs up, adds up to 20 products, shares the public product link, a buyer pays into escrow, delivery is confirmed with the PIN, and an admin pays the seller out.

In scope:
- Seller registration and login, admin login, JWT issuing, and a seeded initial admin.
- Flyway V2 for store name and WhatsApp phone, plus seller profile and payout bank details.
- Seller product endpoints (single create, atomic batch create of 1 to 20, update, list) with a hard cap of 20 products per seller.
- Seller order list and detail.
- Two enrichments to existing buyer-facing responses (public product and buyer order view).
- Cloudinary image URL validation driven by the environment variable `CLOUDINARY_CLOUD_NAME` (Requirement 6).
- V2 indexes on `orders` and `products` (Requirement 4).
- A single seller dashboard summary endpoint, `GET /api/v1/seller/dashboard`, computed in SQL (Requirement 15).
- In-memory rate limiting for four path groups, plus a per-identifier failed-login throttle (Requirement 16).
- Buyer order token recovery by phone number, `POST /api/v1/orders/{id}/recover-token`, allowed only in the states CREATED, DELIVERED and DISPUTED (Requirement 17).

Out of scope: see the Out of Scope section at the end.

The existing escrow behaviour, endpoints, error shape and the 193 passing tests are preserved, except for the two additive response enrichments in Requirements 11 and 12.

Frontend counterpart (informational, not a backend requirement): the app in `frontend/kiosq` reads `VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET` from environment variables and never hardcodes them.

## Assumptions

1. **Account lookup key.** Seller login uses one field, `identifier`, which is either an email or a WhatsApp phone number. A value containing `@` is treated as an email, otherwise as a phone number.
2. **Email case.** Emails are trimmed and lowercased before storage and lookup. V1 has a case-sensitive UNIQUE on `sellers.email`, so V2 adds a unique index on `lower(email)` as the case-insensitive guard.
3. **Phone canonical form.** The WhatsApp phone is normalised with the same rule as buyer phone numbers at order creation (spaces and dashes removed, then the Nigerian pattern check). The normalised string is stored and compared as is. Two different spellings of one number (for example `0803...` and `+234803...`) are treated as different values. Converting between these spellings is out of scope.
4. **Duplicate errors.** A duplicate email or duplicate WhatsApp phone is returned as the existing code `CONFLICT` (HTTP 409) with a message naming the field. No new error code is added for this.
5. **New error codes.** Exceeding the 20-product cap is returned as a new code `PRODUCT_LIMIT_EXCEEDED` (HTTP 422). Exceeding a rate limit is returned as a new code `RATE_LIMITED` (HTTP 429). Both are added to the ErrorCode set.
6. **Ownership hiding.** A seller who requests a product or order owned by another seller gets `NOT_FOUND` (HTTP 404), the same as for a nonexistent id. Existence is never revealed.
7. **Missing bank details at payout time.** A seller can sign up, list products and receive paid orders without bank details. The admin payout queue returns `null` for the missing bank fields and the order is still payable and payable out. The admin obtains the details from the seller outside the system. This is a beta simplification, not a block on purchase.
8. **Existing rows in V2.** The app is unreleased, but V2 stays safe for any existing seller rows. The new columns are added as nullable, existing rows are backfilled (`store_name` from `display_name`, `whatsapp_phone` left null), and NOT NULL is enforced on `store_name` only. Uniqueness on `whatsapp_phone` ignores nulls. Newly registered sellers always have both values.
9. **Token lifetime.** Default token lifetimes are 24 hours for sellers and 8 hours for admins, configurable by environment variables `JWT_SELLER_TTL` and `JWT_ADMIN_TTL` (ISO-8601 durations).
10. **Cloudinary image URL.** Product `imageUrl` must be a Cloudinary_Image_URL for the cloud named by the environment variable `CLOUDINARY_CLOUD_NAME` (property `kiosq.cloudinary.cloud-name`). A host-only check is insufficient because `res.cloudinary.com` serves every Cloudinary customer, so the URL path must also start with this deployment's cloud name. The cloud name is never hardcoded, the application fails startup when it is missing or blank in every profile, and tests must set it. The client uploads to Cloudinary directly with an unsigned preset; the backend never receives image bytes. The frontend reads `VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET` (informational).
11. **Seller phone privacy.** The seller's WhatsApp phone is not exposed publicly. A buyer-side "contact seller" button is out of scope.
12. **Default floor price.** When `floorPriceKobo` is omitted on create, it defaults to `askingPriceKobo`.
13. **Seller order visibility.** Seller order endpoints exclude Orders that were never paid (states CREATED, EXPIRED and CANCELLED).
14. **Dashboard meaning of money values.** `availablePayoutKobo` is money that has been released and is waiting for the admin transfer. It is NOT money the Seller can withdraw. Payouts stay manual in the beta.
15. **Rate limiter scope.** The rate limiter keeps its state in memory in one backend instance. State resets on restart or when the Render free instance sleeps, which is acceptable for the single instance. Only the four path groups and the failed-login throttle in Requirement 16 are limited.
16. **Client IP.** The client IP is derived from the platform's forwarded header only through Spring's trusted-proxy handling (`server.forward-headers-strategy`). A client-supplied `X-Forwarded-For` value does not let a caller choose a bucket. When no trustworthy address is available, the socket address is used.
17. **Recovery residual risk.** Order token recovery uses only the buyer phone number as proof, and is allowed only in the states CREATED, DELIVERED and DISPUTED. It is blocked in PAID and DISPATCHED because the Seller can see the buyer phone and the order id, and the buyer order view shows the delivery PIN in those two states. Allowing recovery there would let a dishonest Seller recover the token, read the PIN and mark the order delivered without delivering. Recovery is also blocked in RELEASABLE, PAID_OUT, REFUNDED, EXPIRED and CANCELLED. That main hole is closed. A Seller can still recover a token in CREATED, DELIVERED or DISPUTED, but the buyer order view returns the delivery PIN only in PAID and DISPATCHED, so nothing sensitive is exposed in the three allowed states. Accepted limitation: a buyer who loses the token while the Order is PAID or DISPATCHED cannot recover it by phone and must use the saved receipt link (Assumption 18). Remaining mitigations: the rate limits (Requirement 16), an audit entry on every successful recovery, and token rotation. Future options: a one-time code sent to the phone, or an admin-assisted reset.
18. **Receipt link (frontend-facing, informational).** The receipt link is generated in the form `/orders/{id}#t=<token>` (approved). The query form `?t=` is accepted but never generated. The frontend saves the token to localStorage and strips it from the address bar with `history.replaceState`. Because the receipt link is the buyer's only backup while the Order is PAID or DISPATCHED (Assumption 17), the frontend prompts the buyer to save it. This needs no backend change.
19. **Login lockout trade-off.** The failed-login throttle (Requirement 16, criteria 18 to 26) is per identifier, not per IP. Anyone who knows a merchant's email or WhatsApp phone can lock that identifier out of login for up to 15 minutes by sending 10 wrong passwords. This is accepted for the beta because the 60 per minute per-IP limit alone would not stop a slow guessing attack on one account. The per-IP default for `/api/v1/auth/**` is 60 per minute because many merchants share one MTN, Airtel or Glo carrier IP.
20. **Money display (frontend-facing, informational).** All money fields in the API stay integer kobo. The frontend formats them to naira with a shared `formatNaira(kobo)` helper. This needs no backend change.

## Glossary

- **Kiosq_API**: The Spring Boot backend that exposes the REST endpoints under /api/v1.
- **Seller**: A row in the `sellers` table. A merchant who lists products.
- **Admin**: A row in the `admins` table, independent of `sellers`.
- **Seller_Profile**: The Seller's `id`, `email`, `fullName` (stored as `display_name`), `storeName`, `whatsappPhone`, bank details (`bankName`, `accountNumber`, `accountName`) and `createdAt`. It never contains the password hash.
- **Admin_Profile**: The Admin's `id` and `email`.
- **Auth_Response**: The JSON body returned by register and login, containing `token` (the JWT) and `profile` (a Seller_Profile or an Admin_Profile).
- **JWT**: A signed token with claim `sub` (the Seller or Admin `id`) and claim `role` (`SELLER` or `ADMIN`), signed with the same secret and accepted by the existing JwtAuthFilter.
- **Identifier**: The single login field for sellers, either an email or a Nigerian WhatsApp phone number.
- **Normalised_Phone**: A phone number after the order-creation normalisation rule is applied (spaces and dashes removed, Nigerian pattern checked).
- **Bank_Details**: The three fields `bankName` (1 to 100 characters), `accountNumber` (exactly 10 digits) and `accountName` (1 to 100 characters).
- **Product**: A row in `products`, owned by one Seller.
- **Floor_Price**: The Seller's private minimum price (`floor_price_kobo`). It is never returned by any public or buyer-facing endpoint.
- **Kobo**: The smallest naira unit. All amounts are integers (Java `long`, SQL `BIGINT`).
- **Max_Order_Kobo**: The configured maximum order value (`MAX_ORDER_KOBO`, default 5,000,000 kobo).
- **Product_Cap**: The maximum of 20 Products per Seller, counting active and inactive Products.
- **Product_Input**: The set of fields accepted for one Product: `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, and (on update only) `active`.
- **Cloudinary_Image_URL**: A URL with scheme `https`, host exactly `res.cloudinary.com` (compared case-insensitively), no userinfo, no explicit port and no fragment, whose path begins with `/${CLOUDINARY_CLOUD_NAME}/image/upload/` (cloud name compared case-sensitively) followed by at least one more non-empty path segment, with no `..` segment, no encoded `..` segment and no backslash.
- **Seller_Order_Summary**: `orderId`, `productId`, `productName`, `state`, `totalKobo`, `buyerName`, `createdAt`, `paidAt`, `dispatchedAt`, `deliveredAt`.
- **Seller_Order_Detail**: A Seller_Order_Summary plus `buyerPhone`, `deliveryAddress`, `deliveryMethod`, `inspectionDeadline`, `productImageUrl` (string, omitted if missing), `payoutKobo` (integer kobo, the item price minus the seller fee of that Order, computed from stored Order values) and `pinLocked` (boolean, true when the Order is locked after 5 wrong PIN attempts).
- **Dashboard_Summary**: The JSON object with exactly the integer fields `availablePayoutKobo`, `lockedInEscrowKobo`, `awaitingPinCount` and `dealsCompletedCount`.
- **Net_Amount**: For one Order, `item_price_kobo - seller_fee_kobo`, from stored Order values.
- **Rate_Limiter**: The custom in-memory token-bucket servlet filter that limits the paths in Requirement 16.
- **Client_IP**: The caller address determined as described in Assumption 16.
- **Recovery_Request**: A call to `POST /api/v1/orders/{id}/recover-token` with body `{ "buyerPhone": "..." }`.
- **Recovery_Allowed_State**: One of the Order states CREATED, DELIVERED or DISPUTED, the only states in which a Recovery_Request can succeed.
- **Valid_Password**: A password of at least 8 characters whose UTF-8 encoding is at most 72 bytes long (BCrypt ignores bytes after the 72nd).
- **Login_Throttle**: The in-memory component, separate from the Rate_Limiter servlet filter, that counts failed login attempts per Login_Identifier_Key.
- **Login_Identifier_Key**: The normalised login identifier: the trimmed, lowercased email when a seller `identifier` contains `@`, otherwise the Normalised_Phone, for seller login, and the trimmed, lowercased email for admin login. Seller login and admin login use separate key spaces.
- **Visible_Order**: An Order whose state is not CREATED, EXPIRED or CANCELLED.
- **Order_Access_Token**: The opaque token that identifies the buyer for one Order (from the escrow spec).
- **Error_Shape**: The JSON error body `{ "code": "...", "message": "..." }` with no other top-level fields.
- **Initial_Admin_Seeder**: The startup component that creates the first Admin from environment variables.

## Requirements

### Requirement 1: Seller Registration

**User Story:** As a merchant, I want to sign up with my details, so that I can start listing products.

#### Acceptance Criteria

1. WHEN a caller without authentication posts `fullName`, `storeName`, `email`, `whatsappPhone` and `password` to `POST /api/v1/auth/register` and all fields pass validation, THE Kiosq_API SHALL create exactly one Seller and return HTTP 201 with an Auth_Response containing a JWT with role `SELLER` and the Seller_Profile.
2. THE Kiosq_API SHALL require `fullName` and `storeName` to each be 1 to 100 characters after trimming, store the trimmed values, and SHALL reject a violating request (including a missing, null or whitespace-only value) with HTTP 400, the error code `VALIDATION_ERROR` and a message naming the invalid field, and create no Seller.
3. THE Kiosq_API SHALL require `email` to be a syntactically valid email address of 1 to 254 characters after trimming, store it trimmed and lowercased, and reject a violating request (including a missing or null value) with HTTP 400, `VALIDATION_ERROR` and a message naming the field, and create no Seller.
4. THE Kiosq_API SHALL require `whatsappPhone` to be a valid Nigerian number under the order-creation phone rule, store its Normalised_Phone, and reject a violating request (including a missing or null value) with HTTP 400, `VALIDATION_ERROR` and a message naming the field, and create no Seller.
5. THE Kiosq_API SHALL require `password` to be a Valid_Password (at least 8 characters and at most 72 bytes in its UTF-8 encoding), store it without trimming or altering it, and reject a violating request (including a missing or null value) with HTTP 400, `VALIDATION_ERROR` and a message naming `password`, and create no Seller.
6. THE Kiosq_API SHALL store the password only as a BCrypt hash.
7. IF the lowercased `email` already belongs to a Seller, THEN THE Kiosq_API SHALL reject the request with HTTP 409, the error code `CONFLICT` and a message naming `email`, and create no Seller.
8. IF the Normalised_Phone already belongs to a Seller, THEN THE Kiosq_API SHALL reject the request with HTTP 409, the error code `CONFLICT` and a message naming `whatsappPhone`, and create no Seller.
9. IF two or more registration requests with the same lowercased email or the same Normalised_Phone are processed at the same time, THEN THE Kiosq_API SHALL create exactly one Seller, return HTTP 201 to one request, and return HTTP 409 with `CONFLICT` to every other request, with no response of status 500.
10. THE Kiosq_API SHALL NOT include the password or the password hash in any response, log line or Audit_Entry.
11. THE Kiosq_API SHALL ignore any `id`, `role`, `createdAt` or bank field supplied in the registration body, so that the created Seller has a server-generated id, role `SELLER`, a server-set creation time and no bank details.
12. IF the request body is missing, is not valid JSON, or the registration request is made with an unsupported content type, THEN THE Kiosq_API SHALL reject the request with HTTP 400 and the error code `VALIDATION_ERROR`, and create no Seller.

### Requirement 2: Seller and Admin Login

**User Story:** As a merchant or the founder, I want to log in with my credentials, so that I can reach my own tools.

#### Acceptance Criteria

1. WHEN a caller posts `identifier` and `password` to `POST /api/v1/auth/login` and the Identifier matches a Seller (by lowercased email when it contains `@`, otherwise by Normalised_Phone) and the password matches the stored BCrypt hash, THE Kiosq_API SHALL return HTTP 200 with an Auth_Response containing a JWT with role `SELLER` and the Seller_Profile.
2. WHEN a caller posts `email` and `password` to `POST /api/v1/auth/admin/login` and the email matches an Admin (case-insensitive) and the password matches the stored BCrypt hash, THE Kiosq_API SHALL return HTTP 200 with an Auth_Response containing a JWT with role `ADMIN` and the Admin_Profile (`id`, `email`).
3. IF the account is not found or the password does not match, THEN THE Kiosq_API SHALL return HTTP 401 with the error code `UNAUTHORIZED` and one identical generic message, so that the status, error code and body are identical in both cases.
4. IF the account is not found, THEN THE Kiosq_API SHALL still perform one BCrypt comparison against a fixed dummy hash before returning, so that the work done does not depend on whether the account exists.
5. IF `identifier`, `email` or `password` is missing, null, or empty after trimming whitespace, THEN THE Kiosq_API SHALL return HTTP 400 with the error code `VALIDATION_ERROR` and perform no account lookup and no BCrypt comparison.
6. THE Kiosq_API SHALL look up `POST /api/v1/auth/login` credentials only in the `sellers` table and `POST /api/v1/auth/admin/login` credentials only in the `admins` table, so that a Seller credential never succeeds on admin login and an Admin credential never succeeds on seller login.
7. THE Kiosq_API SHALL set the JWT `sub` claim to the Seller or Admin `id`, the `role` claim to `SELLER` or `ADMIN`, and an expiry of `JWT_SELLER_TTL` (default 24 hours) after issue time for sellers and `JWT_ADMIN_TTL` (default 8 hours) after issue time for admins, signed with the existing JWT secret.
8. IF `JWT_SELLER_TTL` or `JWT_ADMIN_TTL` is set to a value that is not a positive ISO-8601 duration, THEN THE Kiosq_API SHALL fail startup with an error naming the variable.
9. WHEN a JWT issued by register or login is presented to an existing endpoint, THE Kiosq_API SHALL accept it through the existing JwtAuthFilter without any change to the filter's validation rules.
10. THE Kiosq_API SHALL NOT write any password, password hash or JWT to logs, and SHALL NOT include them in any error message.
11. THE Kiosq_API SHALL allow `POST /api/v1/auth/register`, `POST /api/v1/auth/login` and `POST /api/v1/auth/admin/login` without authentication.
12. IF a login request body is not valid JSON, or `identifier`, `email` or `password` is not a string, THEN THE Kiosq_API SHALL return HTTP 400 with the error code `VALIDATION_ERROR` and perform no account lookup.
13. IF `identifier`, `email` or `password` exceeds 254 characters, THEN THE Kiosq_API SHALL return HTTP 400 with the error code `VALIDATION_ERROR` and perform no account lookup and no BCrypt comparison.
14. IF a login request passes the validation in criteria 5, 12 and 13 and the Login_Throttle has no remaining allowance for its Login_Identifier_Key, THEN THE Kiosq_API SHALL return HTTP 429 `RATE_LIMITED` as defined in Requirement 16 without looking up the password hash and without a BCrypt comparison.

### Requirement 3: Initial Admin Seed

**User Story:** As the founder, I want the first admin account created automatically on first start, so that I can log in to the admin tools without direct database access.

#### Acceptance Criteria

1. WHEN the Kiosq_API starts, the `admins` table has zero rows, and both `INITIAL_ADMIN_EMAIL` and `INITIAL_ADMIN_PASSWORD` are set with at least one non-whitespace character each, THE Initial_Admin_Seeder SHALL create exactly one Admin whose email is the trimmed, lowercased value of `INITIAL_ADMIN_EMAIL` and whose stored password is a BCrypt hash of `INITIAL_ADMIN_PASSWORD`, and SHALL log one INFO line stating that an initial admin was seeded.
2. WHEN the Kiosq_API starts and the `admins` table has at least one row, THE Initial_Admin_Seeder SHALL create no Admin, SHALL leave every existing Admin's email and password hash unchanged, and SHALL log no WARN line about the seed variables.
3. WHEN the Kiosq_API is started any number of times, including two instances starting at the same time against the same database, THE Initial_Admin_Seeder SHALL leave exactly one Admin created by the seed, and a startup that loses the race SHALL continue startup without an error.
4. WHEN the Kiosq_API starts and both `INITIAL_ADMIN_EMAIL` and `INITIAL_ADMIN_PASSWORD` are unset or blank, THE Initial_Admin_Seeder SHALL log one INFO line stating that no initial admin was seeded, SHALL create no Admin, and SHALL continue startup.
5. IF exactly one of `INITIAL_ADMIN_EMAIL` and `INITIAL_ADMIN_PASSWORD` is set and non-blank, THEN THE Initial_Admin_Seeder SHALL log one WARN line naming the missing variable, create no Admin, and continue startup.
6. IF `INITIAL_ADMIN_EMAIL` is not a valid email address of at most 254 characters, or `INITIAL_ADMIN_PASSWORD` is not a Valid_Password (fewer than 8 characters, or a UTF-8 encoding longer than 72 bytes), THEN THE Initial_Admin_Seeder SHALL log one WARN line naming each invalid variable, create no Admin, and continue startup.
7. THE Initial_Admin_Seeder SHALL NOT write the value of `INITIAL_ADMIN_PASSWORD` or its BCrypt hash to any log output.
8. THE Kiosq_API SHALL list `INITIAL_ADMIN_EMAIL`, `INITIAL_ADMIN_PASSWORD`, `JWT_SELLER_TTL`, `JWT_ADMIN_TTL` and `CLOUDINARY_CLOUD_NAME` by name only, with no value after the name, in the backend `.env.example` (together with any rate-limit variable that Requirement 16 makes environment-configurable), and SHALL list `INITIAL_ADMIN_EMAIL`, `INITIAL_ADMIN_PASSWORD` and `CLOUDINARY_CLOUD_NAME` in the existing `backend/render.yaml` with `sync: false`, so that the existing `.env.example` test keeps passing.

### Requirement 4: Database Migration V2

**User Story:** As a developer, I want a new migration for the store name and WhatsApp phone, so that V1 stays untouched and the data model supports the new endpoints.

#### Acceptance Criteria

1. THE Kiosq_API SHALL add the columns `store_name` and `whatsapp_phone` to `sellers` through a new Flyway file `V2__...` and SHALL leave `V1__order_lifecycle_escrow.sql` byte-for-byte unchanged, so that Flyway reports no checksum mismatch for V1 on startup.
2. WHEN V2 is applied on top of V1 on a PostgreSQL database that has existing seller rows, THE Kiosq_API SHALL complete the migration with zero errors, set `store_name` of each existing row to its `display_name`, set `whatsapp_phone` of each existing row to null, and then enforce NOT NULL on `store_name`.
3. THE Kiosq_API SHALL constrain `store_name` to 1 to 100 characters and `whatsapp_phone` (when not null) to the same Nigerian phone pattern used at order creation, and the database SHALL reject any insert or update that violates either constraint.
4. THE Kiosq_API SHALL create a unique index on `lower(email)` and a unique index on `whatsapp_phone` that ignores null values, so that any number of sellers may have a null `whatsapp_phone`.
5. IF an insert or update would duplicate the lowercased email or a non-null `whatsapp_phone` of another Seller, THEN THE Kiosq_API SHALL reject the write at the database level, roll back the write so that no partial data is saved, and the Seller service SHALL report the failure to the caller as `CONFLICT`.
6. THE Kiosq_API SHALL keep the V1 constraint that Bank_Details columns are all null or all non-null, so that after V2 is applied a write setting only some of the Bank_Details columns is still rejected by the database.
7. IF applying V2 fails part-way on PostgreSQL, THEN THE Kiosq_API SHALL leave the `sellers` table, the `orders` table and the `products` table as they were before V2 (no new columns, no new indexes) and SHALL fail startup with an error indicating the migration failure.
8. THE Kiosq_API SHALL create in V2 an index on `orders(seller_id, state)`, an index on `orders(seller_id, created_at DESC)` and an index on `products(seller_id, created_at DESC)`, because V1 has no index on `orders.seller_id`.

### Requirement 5: Seller Profile and Bank Details

**User Story:** As a merchant, I want to view and update my store details and payout bank account, so that I can be paid.

#### Acceptance Criteria

1. WHEN an authenticated Seller requests `GET /api/v1/seller/profile`, THE Kiosq_API SHALL return the Seller_Profile of that Seller, with `bankName`, `accountNumber` and `accountName` as `null` when not set.
2. WHEN an authenticated Seller sends `PUT /api/v1/seller/profile` with `fullName`, `storeName`, `whatsappPhone` and optional Bank_Details, THE Kiosq_API SHALL apply the same validation as Requirement 1 to the first three fields, update the Seller, and return the updated Seller_Profile.
3. THE Kiosq_API SHALL accept the three Bank_Details fields only all present or all absent, and SHALL accept `accountNumber` only as exactly 10 digits (0-9), `bankName` as 1 to 100 characters and `accountName` as 1 to 100 characters after trimming.
4. IF only some of the three Bank_Details fields are present or any of them is invalid, THEN THE Kiosq_API SHALL reject the request with `VALIDATION_ERROR` naming the invalid field and leave the Seller unchanged.
5. WHEN a `PUT /api/v1/seller/profile` request has the three Bank_Details fields absent, THE Kiosq_API SHALL clear the stored Bank_Details.
6. IF the new `whatsappPhone` belongs to a different Seller, THEN THE Kiosq_API SHALL reject the request with `CONFLICT` naming `whatsappPhone` and leave the Seller unchanged.
7. WHEN a `PUT /api/v1/seller/profile` request body contains `email`, `password`, `id` or `createdAt`, THE Kiosq_API SHALL ignore those fields, leave the stored values of those fields unchanged, and process the remaining fields normally.
8. THE Kiosq_API SHALL identify the Seller only from the JWT `sub` claim, and SHALL ignore any seller identifier in the body, path or query.
9. THE Kiosq_API SHALL return Bank_Details only to the owning Seller (this endpoint) and to an authenticated Admin (the existing payout queue), and in no public or buyer-facing response.
10. WHILE a Seller has no Bank_Details, THE Kiosq_API SHALL let buyers order and pay for that Seller's Products, and the existing admin payout queue SHALL return `null` for `bankName`, `accountNumber` and `accountName` of that Seller's Orders.
11. IF the request has no JWT or an invalid JWT, THEN THE Kiosq_API SHALL reject it with HTTP 401 `UNAUTHORIZED`, and IF the JWT has role `ADMIN`, THEN THE Kiosq_API SHALL reject it with HTTP 403 `FORBIDDEN`, and in both cases change nothing.
12. IF a `PUT /api/v1/seller/profile` request fails validation for `fullName`, `storeName` or `whatsappPhone`, THEN THE Kiosq_API SHALL reject the request with `VALIDATION_ERROR` naming the first invalid field and leave the Seller, including Bank_Details, unchanged.

### Requirement 6: Product Validation Rules

**User Story:** As a merchant, I want clear rules for what a product must contain, so that my listings are accepted and buyers see correct prices.

#### Acceptance Criteria

1. THE Kiosq_API SHALL require Product `name` to be 1 to 150 characters after trimming leading and trailing whitespace, and SHALL store the trimmed value.
2. THE Kiosq_API SHALL accept `description` as optional, with a maximum of 2,000 characters, and SHALL treat an omitted or null `description` as empty.
3. THE Kiosq_API SHALL require `imageUrl` to be present, at most 2,048 characters, and a Cloudinary_Image_URL for the cloud name configured in `CLOUDINARY_CLOUD_NAME`, and SHALL reject any other value (including another cloud name, a look-alike host such as `res.cloudinary.com.evil.com`, userinfo, an explicit port, a fragment, a non-`https` scheme, a path without at least one non-empty segment after `/image/upload/`, and a path containing a `..` segment, an encoded `..` segment or a backslash) with `VALIDATION_ERROR`.
4. THE Kiosq_API SHALL require `askingPriceKobo` to be a JSON integer greater than 0 and less than or equal to Max_Order_Kobo, and SHALL reject a JSON decimal, string or exponent value with `VALIDATION_ERROR`.
5. WHERE `floorPriceKobo` is omitted or null, THE Kiosq_API SHALL set the Floor_Price equal to `askingPriceKobo`.
6. WHERE `floorPriceKobo` is supplied, THE Kiosq_API SHALL require it to be a JSON integer with 0 < floor <= `askingPriceKobo`, and SHALL reject a JSON decimal, string or exponent value with `VALIDATION_ERROR`.
7. IF any rule in this requirement is violated, THEN THE Kiosq_API SHALL reject the request with `VALIDATION_ERROR` naming the first invalid field, and SHALL create or change no Product.
8. WHEN a Product body is received, THE Kiosq_API SHALL ignore `id`, `sellerId`, `createdAt` and (on create) `active`, SHALL set `seller_id` from the JWT `sub` claim, and SHALL set `active` to true on create.
9. IF `CLOUDINARY_CLOUD_NAME` (property `kiosq.cloudinary.cloud-name`) is missing or blank, THEN THE Kiosq_API SHALL fail startup, in every profile, with an error naming `CLOUDINARY_CLOUD_NAME`.

### Requirement 7: Create Products (Single and Batch) with the 20-Product Cap

**User Story:** As a merchant, I want to add one product or up to 20 at once, so that I can list my stock quickly.

#### Acceptance Criteria

1. WHEN an authenticated Seller posts one valid Product_Input to `POST /api/v1/seller/products`, THE Kiosq_API SHALL create the Product, set `active` to true, and return HTTP 201 with the Product including `floorPriceKobo`, `active` and `createdAt` (ISO-8601 UTC).
2. WHEN an authenticated Seller posts a list `products` of 1 to 20 Product_Inputs to `POST /api/v1/seller/products/batch`, and every item is valid and the Seller's resulting total Product count is 20 or fewer, THE Kiosq_API SHALL create all items in one database transaction and return HTTP 201 with the created Products in request order, each including `floorPriceKobo`, `active` and `createdAt`.
3. IF the single-create request body is missing or is not a valid JSON object, or the Product_Input fails validation, THEN THE Kiosq_API SHALL reject the request with HTTP 400 and `VALIDATION_ERROR`, naming the first failing field in the message, and create no Product.
4. IF the batch list `products` is missing, null, empty, or has more than 20 items, THEN THE Kiosq_API SHALL reject the request with HTTP 400 and `VALIDATION_ERROR`, and create no Product.
5. IF any item in a batch is invalid, THEN THE Kiosq_API SHALL reject the whole batch with HTTP 400 and `VALIDATION_ERROR`, create no Product, and name the zero-based index and the field of the first failing item in the message (for example `products[3].askingPriceKobo`).
6. IF a create or batch request would make the Seller's total Product count (active and inactive) greater than 20, THEN THE Kiosq_API SHALL reject it with HTTP 422 and `PRODUCT_LIMIT_EXCEEDED` and create no Product, and a batch SHALL count all of its items toward the cap. A request that brings the total to exactly 20 SHALL be accepted.
7. IF two create or batch requests for the same Seller are processed at the same time, THEN THE Kiosq_API SHALL serialise the cap check per Seller (for example by locking the Seller row), so that the Seller never has more than 20 Products and the requests that do not fit within the cap are rejected with `PRODUCT_LIMIT_EXCEEDED`.
8. IF a database error occurs while saving any item of a batch, THEN THE Kiosq_API SHALL roll back the whole batch, create no Product, and return HTTP 500 with `INTERNAL_ERROR`.
9. THE Kiosq_API SHALL NOT provide a product delete endpoint, and a Seller SHALL hide a Product by setting `active` to false.
10. IF the request has no JWT or an invalid or expired JWT, THEN THE Kiosq_API SHALL reject it with HTTP 401 `UNAUTHORIZED`, and IF the JWT has role `ADMIN`, THEN THE Kiosq_API SHALL reject it with HTTP 403 `FORBIDDEN`, and in both cases create no Product.

### Requirement 8: Update and List Own Products

**User Story:** As a merchant, I want to edit, hide and review my products, so that my listings stay accurate.

#### Acceptance Criteria

1. WHEN an authenticated Seller sends `PUT /api/v1/seller/products/{id}` for a Product that the Seller owns, with a valid Product_Input and optional `active`, THE Kiosq_API SHALL update the Product, apply the Requirement 6 rules (including the default Floor_Price when `floorPriceKobo` is omitted), and return HTTP 200 with the updated Product containing `id`, `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, `active` and `createdAt`.
2. WHERE `active` is omitted on update, THE Kiosq_API SHALL leave the Product's `active` value unchanged.
3. IF the Product does not exist or is owned by another Seller, THEN THE Kiosq_API SHALL return HTTP 404 `NOT_FOUND` with an identical message and body in both cases, and change nothing.
4. IF the update body violates a Requirement 6 rule, or `active` is present and is not a boolean, THEN THE Kiosq_API SHALL reject it with HTTP 400 `VALIDATION_ERROR` and leave the Product unchanged, including `active`.
5. WHEN an authenticated Seller requests `GET /api/v1/seller/products`, THE Kiosq_API SHALL return all Products of that Seller (active and inactive) and no Products of any other Seller, ordered by `createdAt` newest first (ties ordered by `id` descending), each with `id`, `name`, `description`, `imageUrl`, `askingPriceKobo`, `floorPriceKobo`, `active` and `createdAt`.
6. WHEN the Seller has no Products, THE Kiosq_API SHALL return an empty list with HTTP 200.
7. WHEN a Product's prices change, THE Kiosq_API SHALL leave the item price, fees and total of every existing Order unchanged, because those values are snapshots taken at order creation.
8. WHEN a Product is set to `active` false, THE Kiosq_API SHALL return HTTP 404 `PRODUCT_NOT_FOUND` from the public product endpoint, and SHALL let existing Orders for that Product continue through their lifecycle unchanged.
9. IF the request has no JWT or an invalid or expired JWT, THEN THE Kiosq_API SHALL reject it with HTTP 401 `UNAUTHORIZED`, and IF the JWT has role `ADMIN`, THEN THE Kiosq_API SHALL reject it with HTTP 403 `FORBIDDEN`, and in both cases change nothing.

### Requirement 9: Seller Order List

**User Story:** As a merchant, I want to see the orders I need to ship, so that I can deliver on time.

#### Acceptance Criteria

1. WHEN an authenticated Seller requests `GET /api/v1/seller/orders`, THE Kiosq_API SHALL return HTTP 200 with the Seller's Visible_Orders as Seller_Order_Summary items, ordered by `createdAt` descending (ties by order id descending), limited to the 100 most recent.
2. THE Kiosq_API SHALL treat as Visible_Orders only Orders in states PAID, DISPATCHED, DELIVERED, RELEASABLE, PAID_OUT, DISPUTED and REFUNDED, and SHALL exclude Orders in states CREATED, EXPIRED and CANCELLED from the list.
3. THE Kiosq_API SHALL return only Orders whose `seller_id` equals the JWT `sub`, and SHALL ignore any seller identifier in the path or query.
4. WHEN the Seller has no Visible_Orders, THE Kiosq_API SHALL return an empty list with HTTP 200.
5. THE Kiosq_API SHALL return `totalKobo` as an integer number of kobo and every timestamp as an ISO-8601 UTC string with a `Z` suffix, with null timestamps omitted.
6. THE Kiosq_API SHALL NOT include the delivery PIN, the encrypted PIN fields, the Order_Access_Token or its hash, the Payment_Reference, the checkout link, or any buyer fee or seller fee value in the list response.
7. IF the request has no JWT or an invalid or expired JWT, THEN THE Kiosq_API SHALL reject it with HTTP 401 `UNAUTHORIZED`, and IF the JWT has role `ADMIN`, THEN THE Kiosq_API SHALL reject it with HTTP 403 `FORBIDDEN`, and in both cases return no order data.
8. IF the list cannot be retrieved because of an internal or database failure, THEN THE Kiosq_API SHALL return an error in the Error_Shape with no partial list and leave all Order data unchanged.

### Requirement 10: Seller Order Detail

**User Story:** As a merchant, I want the delivery details of a paid order, so that I can send the item and enter the PIN.

#### Acceptance Criteria

1. WHEN an authenticated Seller requests `GET /api/v1/seller/orders/{id}` for a Visible_Order that the Seller owns, THE Kiosq_API SHALL return HTTP 200 with a Seller_Order_Detail, including `productImageUrl` (omitted when the Product image is missing), `payoutKobo` and `pinLocked`.
2. THE Kiosq_API SHALL treat an Order as a Visible_Order only while it is in state PAID, DISPATCHED, DELIVERED, RELEASABLE, DISPUTED, PAID_OUT or REFUNDED.
3. IF the Order does not exist, is owned by another Seller, or is in state CREATED, EXPIRED or CANCELLED, THEN THE Kiosq_API SHALL return HTTP 404 `NOT_FOUND` with an identical message and body in all three cases, and SHALL NOT reveal which case applied.
4. IF the `{id}` value is not a well-formed Order identifier, THEN THE Kiosq_API SHALL return the same `NOT_FOUND` response as for a missing Order.
5. THE Kiosq_API SHALL NOT include the delivery PIN, the encrypted PIN fields, the failed PIN attempt count, the Order_Access_Token or its hash, the Payment_Reference, the checkout link, the customer email alias or any buyer fee value in the response, in any state of the Order.
6. THE Kiosq_API SHALL NOT include the Floor_Price of the Product, or any field derived from it, in the response.
7. THE Kiosq_API SHALL compute `payoutKobo` as the stored item price minus the stored seller fee of the Order, as a Java `long` integer number of kobo, and SHALL NOT take any amount from the client.
8. THE Kiosq_API SHALL set `pinLocked` to true when the Order is locked after 5 wrong PIN attempts and to false otherwise, and SHALL NOT expose the attempt count.
9. IF the request has no JWT or an invalid or expired JWT, THEN THE Kiosq_API SHALL reject it with HTTP 401 `UNAUTHORIZED`, and IF the JWT has role `ADMIN`, THEN THE Kiosq_API SHALL reject it with HTTP 403 `FORBIDDEN`, and in both cases return no order data.

### Requirement 11: Public Product Enrichment

**User Story:** As a buyer, I want to see which store a product comes from, so that I trust the link I opened.

#### Acceptance Criteria

1. WHEN a caller requests the existing `GET /api/v1/products/{id}` for an active Product, THE Kiosq_API SHALL return the existing fields (`id`, `name`, `description`, `imageUrl`, `priceKobo`) with the same names, types and values as before this change, and add `sellerStoreName` containing the owning Seller's store name exactly as stored.
2. THE Kiosq_API SHALL NOT include the Floor_Price, the Seller's email, WhatsApp phone, full name, Bank_Details or id in the public product response, and SHALL NOT require authentication for this request.
3. IF the Product does not exist or is inactive, THEN THE Kiosq_API SHALL continue to return `PRODUCT_NOT_FOUND` in the Error_Shape, and the response SHALL NOT contain `sellerStoreName` or any other Seller data.

### Requirement 12: Buyer Order View Enrichment

**User Story:** As a buyer, I want my order page to show the product and store, so that I know what I paid for.

#### Acceptance Criteria

1. WHEN a buyer with a valid Order_Access_Token requests the existing `GET /api/v1/orders/{id}`, THE Kiosq_API SHALL return all existing OrderView fields with unchanged names, types and values, and SHALL add `productName`, `productImageUrl` and `sellerStoreName`.
2. IF the Product or Seller data for an added field is missing, THEN THE Kiosq_API SHALL omit that field (NON_NULL inclusion), return the remaining fields that have data, and respond with the same success outcome as when all fields are present.
3. IF the Order_Access_Token is missing or does not match the Order, THEN THE Kiosq_API SHALL reject the request with `FORBIDDEN` and SHALL NOT include `productName`, `productImageUrl` or `sellerStoreName` in the response.
4. THE Kiosq_API SHALL NOT add any Seller field other than `sellerStoreName`, any Product field other than `productName` and `productImageUrl`, or the Floor_Price to the OrderView, and SHALL NOT include the Seller's bank details, phone number or login details in the OrderView.
5. THE Kiosq_API SHALL keep the existing rules for who sees `deliveryPin` unchanged: only a request with the valid Order_Access_Token of an Order in PAID or DISPATCHED state receives it.
6. WHEN the Product's name or image or the Seller's store name changes after the Order is created, THE Kiosq_API SHALL return the current stored value in the next `GET /api/v1/orders/{id}` response.

### Requirement 13: Security and Preservation

**User Story:** As the founder, I want the new endpoints to keep the existing security and money rules, so that nothing in the escrow core regresses.

#### Acceptance Criteria

1. IF any new endpoint returns an error, THEN THE Kiosq_API SHALL return it in the Error_Shape with a code taken from the existing ErrorCode list, `PRODUCT_LIMIT_EXCEEDED` or `RATE_LIMITED`, and the response body SHALL contain no stack trace, exception class name, SQL text or file path.
2. THE Kiosq_API SHALL expose every new endpoint under `/api/v1`.
3. THE Kiosq_API SHALL represent every amount handled by the new endpoints as a whole number of kobo in a Java `long`, and SHALL reject any amount in a request that is not a whole number with an error in the Error_Shape and no state change.
4. THE Kiosq_API SHALL serialise every timestamp returned by the new endpoints as an ISO-8601 UTC string with a `Z` suffix.
5. IF a request to an `/api/v1/admin/**` endpoint carries a token with role `SELLER`, or a request to an `/api/v1/seller/**` endpoint carries a token with role `ADMIN`, THEN THE Kiosq_API SHALL reject the request with an authorization error in the Error_Shape, and the JwtAuthFilter validation semantics SHALL remain unchanged from the existing behaviour.
6. THE Kiosq_API SHALL NOT write any password, password hash, JWT, Order_Access_Token or delivery PIN to logs, and SHALL NOT include any of these values in any error message or error response body.
7. WHEN the feature is implemented, THE Kiosq_API SHALL return responses for every existing endpoint that are identical in status, fields and values to the responses before the feature, except for the additions defined in Requirements 11 and 12, and all 193 existing tests SHALL pass with zero failures and zero tests removed or disabled.
8. IF a request to a new endpoint comes from an origin other than the configured frontend origin, THEN THE Kiosq_API SHALL NOT include cross-origin access headers permitting that origin in the response.
9. THE Kiosq_API SHALL apply the existing CORS rules (only the configured frontend origin is permitted) to every new endpoint, including `GET /api/v1/seller/dashboard`, `POST /api/v1/orders/{id}/recover-token` and the `429` responses of the Rate_Limiter.
10. THE Kiosq_API SHALL add `POST /api/v1/orders/{id}/recover-token` to the public path list (no JWT and no Order_Access_Token required), SHALL keep `/api/v1/auth/**` public, and SHALL keep every other path's authentication rule unchanged.
11. THE Kiosq_API SHALL return responses for every existing endpoint that are identical in status, fields and values to the responses before this amendment, except for the additions defined in Requirements 11 and 12.

### Requirement 14: Testability

**User Story:** As a developer, I want clear test targets for the new logic, so that validation, atomicity and isolation are proven before real money flows.

#### Acceptance Criteria

1. THE test suite SHALL include jqwik property tests, each running at least 500 generated cases, that cover: Product validation (asking price, Floor_Price, name length, description length, Cloudinary_Image_URL), phone and email normalisation (normalising a value twice yields the same result as normalising it once), and the default Floor_Price rule.
2. THE test suite SHALL include a jqwik property test running at least 200 generated batches, each containing 0 to 25 items with randomly placed invalid items, that verifies both of the following: a batch is accepted only when every item is valid and the Seller's resulting Product count would be 20 or fewer, and every rejected batch leaves the Seller's Product count unchanged.
3. THE test suite SHALL include a jqwik property test running at least 200 generated Seller pairs that verifies, for each pair, that neither Seller can read, update or list the other Seller's Products or Orders, and that the response for another Seller's resource is identical in status and body to the response for a nonexistent id.
4. THE test suite SHALL include a jqwik property test running at least 200 generated cases that verifies no seller-facing, buyer-facing or public response from the new or enriched endpoints contains any of the following: the Floor_Price of a party other than the requester, the password hash, the delivery PIN (except where the existing rule shows it to the buyer), or the Order_Access_Token hash.
5. THE test suite SHALL include Testcontainers integration tests for each of these scenarios: register then login by email, register then login by phone, duplicate email differing only in letter case, concurrent duplicate registration (at least 2 simultaneous requests, exactly 1 succeeds), admin login, Seller-token rejection on admin login and Admin-token rejection on seller endpoints, Initial_Admin_Seeder (Admin created when none exists, skipped when an Admin exists, skipped when the variables are absent, warning logged when only one variable is set), batch rollback when one item is invalid, concurrent creates at the cap boundary (the Seller's Product count never exceeds 20), and the V2 migration applied on top of V1 with pre-existing seller rows preserved.
6. THE test suite SHALL run to completion with no outbound network access, and IF a property fails, THEN THE test suite SHALL report the random seed and the minimal failing input.
7. THE test suite SHALL include a jqwik property test running at least 500 generated cases that verifies, for generated Seller pairs and generated order sets across all states, that each Dashboard_Summary field equals the value computed by an independent in-test oracle, and that orders of the other Seller never change the result.
8. THE test suite SHALL include a jqwik property test running at least 500 generated cases that verifies Cloudinary_Image_URL validation accepts only the exact host, cloud name and `/image/upload/` prefix, and rejects look-alikes (another cloud name, `res.cloudinary.com.evil.com`, userinfo, an explicit port, a `..` segment, the `http` scheme).
9. THE test suite SHALL include a jqwik property test running at least 200 generated cases that verifies, with a controllable clock, that a token bucket never admits more than its capacity under N concurrent callers and refills at the configured rate.
10. THE test suite SHALL include a jqwik property test running at least 200 generated cases that verifies phone normalisation in the Recovery_Request is idempotent and that a wrong phone, a missing phone, a nonexistent order and an Order in any of the seven blocked states (with the correct phone) produce identical responses.
11. THE test suite SHALL include Testcontainers integration tests for each of these scenarios: recover-token succeeds in each of the three Recovery_Allowed_States CREATED, DELIVERED and DISPUTED with rotation (the old token is rejected, the new token is accepted, one `ORDER_TOKEN_RECOVERED` audit row exists), recover-token with the correct phone returns the identical 403 `FORBIDDEN` body in each of the seven blocked states PAID, DISPATCHED, RELEASABLE, PAID_OUT, REFUNDED, EXPIRED and CANCELLED with no audit row and an unchanged token hash, HTTP 429 with a `Retry-After` header on each of the four covered path groups, the 11th login attempt for one identifier returning 429 after 10 failures (including when the 11th carries the correct password), the 60 per minute per-IP boundary on `/api/v1/auth/**` (the 60th request admitted and the 61st rejected with 429), the dashboard aggregate against seeded orders, existence of the three V2 indexes, and the Initial_Admin_Seeder scenarios from criterion 5.
12. THE test suite SHALL set the property `kiosq.cloudinary.cloud-name` (through the `DynamicPropertySource` registration in `AbstractPostgresIT` and in every other test context), and SHALL set high rate limits in the default test configuration so that existing tests keep passing, with integration tests able to lower the limits through configuration.
13. THE test suite SHALL include a jqwik property test running at least 200 generated cases, with a controllable clock, that verifies for the Login_Throttle: no more than 10 failed attempts are evaluated per 15-minute window per Login_Identifier_Key, a successful login clears the failure count, the 11th attempt inside the window returns `RATE_LIMITED` even with the correct password, a 400 outcome consumes no allowance, unknown accounts are counted exactly like known accounts, and the allowance returns after the window passes.
14. THE test suite SHALL include a jqwik property test running at least 500 generated cases, including multi-byte characters, that verifies a password is accepted if and only if it has at least 8 characters and its UTF-8 encoding is at most 72 bytes, and that a rejected password yields `VALIDATION_ERROR` naming `password`.

### Requirement 15: Seller Dashboard Summary

**User Story:** As a merchant, I want a summary of my money and orders, so that I can see what is held, what is waiting for payout and how many deals I have completed.

#### Acceptance Criteria

1. WHEN an authenticated Seller requests `GET /api/v1/seller/dashboard`, THE Kiosq_API SHALL return HTTP 200 with a Dashboard_Summary containing exactly the integer fields `availablePayoutKobo`, `lockedInEscrowKobo`, `awaitingPinCount` and `dealsCompletedCount`, and no other field.
2. THE Kiosq_API SHALL compute `lockedInEscrowKobo` as the sum of the Net_Amount of the Seller's Orders in states PAID, DISPATCHED, DELIVERED and DISPUTED.
3. THE Kiosq_API SHALL compute `availablePayoutKobo` as the sum of the Net_Amount of the Seller's Orders in state RELEASABLE.
4. THE Kiosq_API SHALL compute `awaitingPinCount` as the count of the Seller's Orders in state DISPATCHED, including Orders that are PIN-locked.
5. THE Kiosq_API SHALL compute `dealsCompletedCount` as the count of the Seller's Orders in state PAID_OUT.
6. THE Kiosq_API SHALL exclude Orders in states CREATED, EXPIRED, CANCELLED and REFUNDED from every field.
7. THE Kiosq_API SHALL compute every field with SQL aggregate queries over all of the Seller's Orders (not limited to the 100 most recent and not computed in application memory from a loaded list), using one query where possible.
8. WHEN the Seller has no Orders in the counted states, THE Kiosq_API SHALL return 0 (never null) for each field.
9. THE Kiosq_API SHALL return money fields as Java `long` (SQL `BIGINT`) sums that do not overflow for any number of Orders each at most Max_Order_Kobo, and SHALL return counts as non-negative integers.
10. THE Kiosq_API SHALL count only Orders whose `seller_id` equals the JWT `sub`, and SHALL ignore any seller identifier in the path, query or body.
11. THE Kiosq_API SHALL NOT include buyer data, the Floor_Price, tokens, the delivery PIN or any Payment_Reference in the response.
12. IF the request has no JWT or an invalid or expired JWT, THEN THE Kiosq_API SHALL reject it with HTTP 401 `UNAUTHORIZED`, and IF the JWT has role `ADMIN`, THEN THE Kiosq_API SHALL reject it with HTTP 403 `FORBIDDEN`, and in both cases return no summary data.
13. THE Kiosq_API SHALL serve the summary using the V2 index on `orders(seller_id, state)` (Requirement 4.8).
14. IF the summary cannot be computed because of an internal or database failure, THEN THE Kiosq_API SHALL return an error in the Error_Shape with no partial summary.

### Requirement 16: Rate Limiting

**User Story:** As the founder, I want abusive or repeated calls to sensitive endpoints slowed down, so that passwords, delivery PINs and order tokens are harder to guess.

#### Acceptance Criteria

1. THE Rate_Limiter SHALL be a custom in-memory token-bucket servlet filter that uses no external service, and its state SHALL be per instance and reset on restart.
2. THE Rate_Limiter SHALL limit requests to `/api/v1/auth/**` per Client_IP, with a default of 60 requests per minute, because many merchants share one carrier IP.
3. THE Rate_Limiter SHALL limit `POST /api/v1/orders/{id}/recover-token` per order id with a default of 5 requests per hour AND per Client_IP with a default of 20 requests per hour, and a request SHALL be admitted only when both buckets have capacity.
4. THE Rate_Limiter SHALL consume tokens for every recover-token attempt, whether the attempt succeeds or fails.
5. THE Rate_Limiter SHALL limit `POST /api/v1/seller/orders/{id}/deliver` per Client_IP, with a default of 60 requests per minute.
6. THE Rate_Limiter SHALL limit `POST /api/v1/webhooks/flutterwave` per Client_IP, with a default of 600 requests per minute, so that real Flutterwave events and retries are not dropped (a dropped webhook is not fatal because the buyer order page also confirms payments).
7. THE Kiosq_API SHALL read every limit from the `kiosq.ratelimit.*` configuration with the defaults above, and IF any configured limit or period is not a positive value, THEN THE Kiosq_API SHALL fail startup with an error naming the property.
8. IF a request exceeds a limit, THEN THE Rate_Limiter SHALL respond with HTTP 429, the error code `RATE_LIMITED`, a generic message in the Error_Shape, and a `Retry-After` header holding a whole number of seconds that is at least 1 and equals the time until a token is available.
9. IF a request is blocked, THEN THE Rate_Limiter SHALL change no state, write no audit entry, and neither read nor log the request body.
10. THE Rate_Limiter SHALL run before authentication and request body parsing for the covered paths.
11. THE Rate_Limiter SHALL NOT limit any path outside criteria 2 to 6, including order creation and product endpoints, and the Login_Throttle in criteria 18 to 26 SHALL be the only other limit.
12. THE Rate_Limiter SHALL derive the Client_IP as described in Assumption 16, so that a client-supplied `X-Forwarded-For` header does not let a caller choose a bucket.
13. THE Rate_Limiter SHALL keep at most 10,000 live buckets, evict buckets idle for 1 hour, and WHEN the cap is reached SHALL evict the oldest idle buckets first.
14. IF eviction cannot free space when the cap is reached, THEN THE Rate_Limiter SHALL reject the request with HTTP 429 `RATE_LIMITED` (it SHALL NOT admit the request unlimited).
15. WHEN N requests arrive concurrently for one bucket, THE Rate_Limiter SHALL admit at most the bucket capacity of them.
16. THE Rate_Limiter SHALL NOT log tokens, PINs, phone numbers or request bodies, and SHALL log at most the path pattern and a truncated or hashed IP at WARN level, throttled so that a flood does not produce a log flood.
17. THE Kiosq_API SHALL let integration tests raise or lower the limits through configuration.
18. THE Login_Throttle SHALL count failed login attempts per Login_Identifier_Key, independent of Client_IP, with a default of 10 failed attempts per 15 minutes, configurable through `kiosq.ratelimit.login-failures.max` and `kiosq.ratelimit.login-failures.window`.
19. WHEN a login request has passed validation and its Login_Identifier_Key has already used its allowance of failed attempts within the window, THE Kiosq_API SHALL return HTTP 429, the error code `RATE_LIMITED` and a `Retry-After` header holding a whole number of seconds, at least 1, equal to the time until the oldest failure leaves the window.
20. WHILE a Login_Identifier_Key has no remaining allowance, THE Kiosq_API SHALL return the 429 response without looking up the account, without checking the password and without a BCrypt comparison, so that a correct password gets the same response as a wrong one.
21. WHEN a login attempt ends in HTTP 401 (including an unknown account), THE Login_Throttle SHALL record one failure for its Login_Identifier_Key, and a request that ends in HTTP 400 or HTTP 429 SHALL NOT record a failure.
22. WHEN a login attempt succeeds, THE Login_Throttle SHALL clear the failure count of its Login_Identifier_Key.
23. THE Login_Throttle SHALL count unknown accounts exactly like known accounts, so that the throttle and its 429 response do not reveal whether an account exists.
24. THE Login_Throttle SHALL reserve each attempt atomically before the password comparison, so that N concurrent requests for one Login_Identifier_Key cause at most 10 password comparisons per window.
25. THE Login_Throttle SHALL hold the Login_Identifier_Key in memory only as a SHA-256 hash, and SHALL NOT log the identifier, its hash or the password.
26. THE Login_Throttle SHALL apply the same memory bounds and eviction rules as criteria 13 and 14 (at most 10,000 live entries, entries idle for 1 hour evicted, oldest idle entries evicted first, and rejection with 429 `RATE_LIMITED` when eviction cannot free space), with its state per instance and reset on restart.

### Requirement 17: Order Token Recovery

**User Story:** As a buyer who lost my order link, I want to get back into my order with the phone number I used at checkout, so that I can see my delivery PIN and order status.

> **Founder sign-off required.** This requirement uses only the phone number as proof. Recovery is allowed only in CREATED, DELIVERED and DISPUTED. It is blocked in PAID and DISPATCHED so that a Seller, who sees the buyer phone and the order id, cannot recover the token while the delivery PIN is active. Accepted limitation: a buyer who loses the token in PAID or DISPATCHED must use the receipt link. See Assumption 17.

#### Acceptance Criteria

1. WHEN a caller without authentication posts `{ "buyerPhone": "..." }` to `POST /api/v1/orders/{id}/recover-token`, the normalised phone equals the Order's stored buyer phone and the Order is in a Recovery_Allowed_State, THE Kiosq_API SHALL return HTTP 200 with `{ "accessToken": "<plain token>" }`.
2. THE Kiosq_API SHALL normalise `buyerPhone` with the Normalised_Phone rule used at order creation.
3. IF the body is missing, is not valid JSON, `buyerPhone` is missing, blank or not a string, or the value is not a valid Nigerian phone number, THEN THE Kiosq_API SHALL return HTTP 400 `VALIDATION_ERROR` and perform no Order lookup.
4. THE Kiosq_API SHALL load the Order under a row lock before comparing phones.
5. IF the Order does not exist, the `{id}` is malformed, the normalised phone does not equal the stored buyer phone, or the Order state is not a Recovery_Allowed_State (that is PAID, DISPATCHED, RELEASABLE, PAID_OUT, REFUNDED, EXPIRED or CANCELLED), THEN THE Kiosq_API SHALL return HTTP 403 `FORBIDDEN` with one identical generic message and an identical body in all of these cases, change no Order state, write no audit entry, rotate no token and return no token.
6. THE Kiosq_API SHALL, for every Recovery_Request that passes validation, perform the same constant-time phone comparison whatever the Order state (and against a fixed dummy value when the Order does not exist or the `{id}` is malformed), and SHALL evaluate the Order state only after the comparison, so that neither the response nor its timing reveals whether the phone matched.
7. WHEN the phone matches and the Order is in a Recovery_Allowed_State, THE Kiosq_API SHALL generate a new Order_Access_Token with the existing token service (32 random bytes, base64url encoded), store only its SHA-256 hash replacing the old hash in the same transaction, and make the old token stop working immediately.
8. WHEN the phone matches and the Order is in a Recovery_Allowed_State, THE Kiosq_API SHALL write exactly one audit entry with action `ORDER_TOKEN_RECOVERED`, actor BUYER and the order id, and the entry SHALL contain no token, no phone number and no delivery PIN.
9. THE Kiosq_API SHALL return the plain token only in that 200 response, and SHALL NOT include the delivery PIN in the response or in the audit entry.
10. THE Kiosq_API SHALL serialise concurrent recoveries for one Order with the row lock, so that exactly the last committed token is valid.
11. THE Kiosq_API SHALL allow recovery only in the states CREATED, DELIVERED and DISPUTED.
12. THE Kiosq_API SHALL change no Order state, ledger entry or delivery PIN when recovering a token.
13. THE Kiosq_API SHALL apply the rate limits of Requirement 16.3 to this endpoint.
14. THE Kiosq_API SHALL NOT write the plain token, the phone number or the delivery PIN to logs or error messages.

## Out of Scope

- Dashboard analytics: only the single `GET /api/v1/seller/dashboard` summary exists. No views, offers, charts or trends.
- Storefront catalog grids.
- JSONB product attributes.
- An image upload endpoint (the client uploads to Cloudinary directly and supplies the resulting Cloudinary_Image_URL).
- Password reset, refresh tokens and email verification.
- Rate limiting of any path other than the four path groups in Requirement 16, and distributed rate limiting.
- A one-time code for token recovery, and an admin-assisted token reset (future options, see Assumption 17).
- Product delete (hide with `active` false instead).
- Notifications of any kind.
- Exposing the seller's WhatsApp phone to buyers, and WhatsApp share logic (frontend only).
- Changing the escrow state machine, ledger, payment or release logic.
- Email change, password change and phone spelling conversion (`0803...` to `+234803...`).
