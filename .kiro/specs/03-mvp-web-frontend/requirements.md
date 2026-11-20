# Requirements Document

## Introduction

This spec covers the Kiosq web Frontend for the beta MVP loop: seller sign up, product creation with photos, WhatsApp sharing, buyer checkout through Flutterwave, the buyer order page, seller order handling and the founder admin page. The backend for the loop is already built (specs `order-lifecycle-escrow` and `02-mvp-auth-catalog`). The Frontend lives in `frontend/kiosq/` (React 19, TypeScript, Vite, Tailwind CSS v4, React Router, pnpm) and is designed mobile-first for a 390px canvas.

One small backend change is included (Requirement 23, decision D-004).

**Priority and task order**

- P1: Requirements 1 to 20 and 23 to 25.
- P2: Requirements 21 and 22.
- Task order: foundations (1 to 3), seller path (4 to 12, 17 to 19, 23), buyer path (13 to 16), admin (20), hardening (24, 25), then P2 (21, 22).

**Decisions applied**

- D-001 and D-007: the buyer fee is shown as its own labelled "Kiosq fee" line, always, including "Kiosq fee: ₦0". The seller fee is never shown to buyers.
- D-002: the Frontend is built now for the MVP loop.
- D-003: the transactions page has no total sales, dispute rate or total paid out cards.
- D-004: `productImageUrl` is added to the seller order list response.
- D-005: no "More from this seller" on the buyer product page.
- D-006: no delivery person PIN page. Only the signed-in Seller enters the PIN.
- D-008: bulk share takes 1 to 4 products with a layout that fits the count.
- The AI haggling persona name (Ara or Jade) is undecided, so no screen uses either name.

## Glossary

- **Frontend**: The React web application in `frontend/kiosq/`.
- **API**: The Kiosq Spring Boot backend under `/api/v1`.
- **API_Client**: The single Frontend module in `src/api/` that makes every HTTP request to the API.
- **Seller**: A signed-in merchant who sells through Kiosq.
- **Buyer**: A person who opens a product link and pays, with no account.
- **Admin**: The founder, signed in to the admin page.
- **Seller_JWT**: The Seller access token, stored in localStorage under `kiosq.seller.jwt`.
- **Admin_JWT**: The Admin access token, stored in sessionStorage under `kiosq.admin.jwt`.
- **Order_Token**: The per-order Buyer credential, stored in localStorage under `kiosq.order.<orderId>` and sent as the `X-Order-Token` header.
- **Receipt_Link**: The Buyer backup link `<origin>/orders/<id>#t=<token>`.
- **Naira_Formatter**: The shared helper `formatNaira(kobo)` in `src/lib/`.
- **Naira_Parser**: The shared helper `parseNairaToKobo(text)` in `src/lib/`.
- **Beta_Cap**: The beta order limit of ₦50,000, equal to 5,000,000 kobo.
- **Image_Pipeline**: The Frontend code that resizes, re-encodes and uploads a photo to Cloudinary.
- **Cloudinary_URL_Check**: The rule that an image URL must start with `https://res.cloudinary.com/<VITE_CLOUDINARY_CLOUD_NAME>/image/upload/`.
- **Sticker_Label**: The constant text "Pay Safe with Kiosq", defined once.
- **Coming_Soon_Marker**: The shared component that renders a feature disabled and labelled "Coming Soon".
- **Share_Sheet**: The Frontend panel that shares a product image and caption to WhatsApp.
- **Order_Page**: The Buyer page at `/orders/:orderId`.
- **Seller_Order_List**: The Seller page at `/app/orders` that lists orders from `GET /api/v1/seller/orders`.
- **Owner_View**: The variant of the product page shown to the Seller who owns the product, with Edit and Share instead of Buy.
- **Security_Headers**: The HTTP response headers set by the Vercel configuration, as defined in security.md.

## Requirements

### Requirement 1: Project foundation, routing and API client

**User Story:** As a developer, I want one routed app and one API client, so that every screen calls the API the same safe way.

#### Acceptance Criteria

1. THE Frontend SHALL provide the routes `/`, `/signup`, `/login`, `/app`, `/app/products`, `/app/products/new`, `/app/products/:id`, `/app/orders`, `/app/orders/:id`, `/app/profile`, `/p/:productId`, `/orders/:orderId`, `/admin/login` and `/admin`.
2. THE API_Client SHALL be the only Frontend module that calls `fetch`.
3. THE API_Client SHALL read the API origin from `VITE_API_BASE_URL`, and THE Frontend SHALL list `VITE_API_BASE_URL` in `.env.example`.
4. WHEN a request goes to a Seller path, THE API_Client SHALL send the Seller_JWT as `Authorization: Bearer` only to the API origin.
5. WHEN a request goes to an Admin path, THE API_Client SHALL send the Admin_JWT as `Authorization: Bearer` only to the API origin.
6. WHEN a request goes to a Buyer order path, THE API_Client SHALL send the Order_Token only as the `X-Order-Token` header.
7. WHEN the API returns 401 to a Seller request, THE API_Client SHALL clear the Seller_JWT and THE Frontend SHALL navigate to `/login`.
8. WHEN the API returns 401 to an Admin request, THE API_Client SHALL clear the Admin_JWT and THE Frontend SHALL navigate to `/admin/login`.
9. WHEN the API returns 403, THE Frontend SHALL show "You are not allowed to do this" and THE API_Client SHALL NOT retry the request.
10. WHEN the API returns 429, THE Frontend SHALL show "Too many tries, wait a minute" and THE API_Client SHALL NOT retry the request.
11. WHEN the API returns an error body, THE API_Client SHALL parse the body as `{ code, message }` and expose both fields to the calling screen.
12. IF a request fails with a network error or a 5xx status, THEN THE Frontend SHALL show an error state with a retry action.
13. WHEN a visitor without a Seller_JWT opens a path under `/app`, THE Frontend SHALL redirect to `/login`.
14. WHEN a visitor without an Admin_JWT opens `/admin`, THE Frontend SHALL redirect to `/admin/login`.

### Requirement 2: Shared money helpers

**User Story:** As a Seller or Buyer, I want every amount shown and typed in naira, so that I never see or enter raw kobo.

#### Acceptance Criteria

1. WHEN the Naira_Formatter receives an integer kobo value, THE Naira_Formatter SHALL return the naira amount with the ₦ symbol and thousands separators, using integer and string math only.
2. THE Naira_Formatter SHALL show kobo digits only WHEN the kobo remainder is not zero.
3. WHEN the Naira_Parser receives text, THE Naira_Parser SHALL strip commas and spaces and convert the text to integer kobo using string math only.
4. IF the text has more than 2 decimal places, THEN THE Naira_Parser SHALL return an error.
5. IF the text is empty, non-numeric or negative, THEN THE Naira_Parser SHALL return an error.
6. IF the parsed value is above the Beta_Cap, THEN THE Naira_Parser SHALL return an error that names ₦50,000.
7. FOR ALL integer kobo values from 0 to the Beta_Cap, parsing the output of the Naira_Formatter SHALL return the original kobo value (round-trip property).
8. THE Frontend SHALL format every money value through the Naira_Formatter and SHALL NOT format money inline with `/100`, `toFixed` or template strings.

### Requirement 3: Design system, fonts, icons and shared UI states

**User Story:** As a Seller or Buyer on a weak phone connection, I want light, consistent, safe pages, so that the app loads fast and feels trustworthy.

#### Acceptance Criteria

1. THE Frontend SHALL apply the Ink & Paper design system from DESIGN.md: paper `#FAFAFA`, ink `#0A0A0A`, 2px black borders, pill buttons and no gradients.
2. THE Frontend SHALL use Kiosq green `#25D366`, and `#15803D` for text on light backgrounds, for positive and trust states, and THE Frontend SHALL pair every green element with an icon and words.
3. THE Frontend SHALL render error and warning states in red or amber and SHALL NOT render them in green.
4. THE Frontend SHALL self-host Plus Jakarta Sans and render icons as inline SVG.
5. THE Frontend SHALL NOT load Google Fonts, a Material Symbols CDN, the Tailwind CDN script, analytics or any other third-party script.
6. THE Frontend SHALL give every interactive control a touch target of at least 44px, and every pill button a height of at least 48px.
7. WHILE a list or page is loading, THE Frontend SHALL show a loading state.
8. WHEN a list has no items, THE Frontend SHALL show an empty state.
9. IF a list or page fails to load, THEN THE Frontend SHALL show an error state.
10. THE Frontend SHALL render all user and API text as text and SHALL NOT use `dangerouslySetInnerHTML` or `eval`.
11. THE Frontend SHALL write "delivery person" and SHALL NOT write "rider" in any visible text.
12. THE Frontend SHALL NOT show any claim forbidden by the copy rules in product.md or by the prototype review in `docs/ideas/2026-11-20-prototype-review.md`, including "100% Safe Escrow", "Verified Stock", "Verified by Kiosq", "100% floor preserved", invented ratings and deal counts, and "24-hour return guarantee".
13. WHEN the Frontend shows an uploaded image, THE Frontend SHALL render an `<img>` whose Cloudinary URL includes `f_auto,q_auto,w_<width>`, and SHALL lazy-load images below the fold.

### Requirement 4: Landing page

**User Story:** As a visitor, I want to understand Kiosq quickly, so that I can sign up or trust a link I received.

#### Acceptance Criteria

1. WHEN a visitor opens `/`, THE Frontend SHALL show the Kiosq purpose, how escrow works in plain words, and links to `/signup` and `/login`.
2. THE Frontend SHALL write only claims allowed by the copy rules, such as "Your money is held in escrow until you confirm delivery" and "Pay safe with Kiosq".
3. THE Frontend SHALL NOT show invented numbers, testimonials or seller counts on the landing page.
4. WHERE a landing page section needs a feature outside the MVP loop, THE Frontend SHALL render the section with the Coming_Soon_Marker.

### Requirement 5: Seller sign up and login

**User Story:** As a Seller, I want to sign up and log in fast, so that I can start selling within 60 seconds.

#### Acceptance Criteria

1. WHEN a visitor opens `/signup`, THE Frontend SHALL show a form that asks only for the fields the registration endpoint requires and SHALL NOT ask for bank details.
2. WHEN the Seller submits valid signup details, THE API_Client SHALL call `POST /api/v1/auth/register`, THE Frontend SHALL store the Seller_JWT and THE Frontend SHALL navigate to `/app`.
3. WHEN the Seller submits valid login details, THE API_Client SHALL call `POST /api/v1/auth/login`, THE Frontend SHALL store the Seller_JWT and THE Frontend SHALL navigate to `/app`.
4. IF the login request returns 401, THEN THE Frontend SHALL show "Wrong details, try again".
5. IF the API returns a validation error, THEN THE Frontend SHALL show the message next to the form.
6. WHEN the Seller chooses logout, THE Frontend SHALL clear the Seller_JWT and navigate to `/login`.
7. THE Frontend SHALL NOT decide authorization from a decoded token, and THE Frontend SHALL use token decoding only to show an "expires soon" notice.

### Requirement 6: Seller dashboard

**User Story:** As a Seller, I want to see my money and orders at a glance, so that I know what needs my attention.

#### Acceptance Criteria

1. WHEN the Seller opens `/app`, THE Frontend SHALL call `GET /api/v1/seller/dashboard` and show money held in escrow, money ready for payout, orders awaiting a PIN and deals completed.
2. THE Frontend SHALL take the four dashboard numbers only from the dashboard response and SHALL NOT add up orders in the browser.
3. THE Frontend SHALL label money ready for payout "Waiting for payout" and SHALL NOT promise a payout time.
4. THE Frontend SHALL show a greeting that includes the store name.
5. THE Frontend SHALL show the latest products and the latest orders with links to `/app/products` and `/app/orders`.
6. WHERE a dashboard element has no backend (views, offers, growth charts, AI assistant card, catalog link), THE Frontend SHALL render the element with the Coming_Soon_Marker and label any figure in it "Sample".
7. IF the dashboard request fails, THEN THE Frontend SHALL show an error state with a retry action.

### Requirement 7: Cloudinary image pipeline

**User Story:** As a Seller on a phone, I want photos uploaded small and safe, so that uploads are fast and my location is not leaked.

#### Acceptance Criteria

1. WHEN the Seller picks a photo, THE Image_Pipeline SHALL reject any file that is not jpg, png or webp, and any file above 5 MB, with a clear message.
2. WHEN a photo passes validation, THE Image_Pipeline SHALL draw the photo on a canvas at a maximum of 1600px on the longest side and re-encode the photo as JPEG or WebP at about 0.8 quality, which removes EXIF data.
3. THE Image_Pipeline SHALL upload to Cloudinary with the unsigned preset named in `VITE_CLOUDINARY_UPLOAD_PRESET` and the cloud name in `VITE_CLOUDINARY_CLOUD_NAME`.
4. IF `VITE_CLOUDINARY_CLOUD_NAME` or `VITE_CLOUDINARY_UPLOAD_PRESET` is missing, THEN THE Frontend SHALL show a developer error and disable the upload action.
5. THE Image_Pipeline SHALL run at most 3 uploads in parallel and show progress for each photo.
6. IF an upload fails, THEN THE Image_Pipeline SHALL mark that photo failed and allow a retry of the failed photos only.
7. WHEN Cloudinary returns a URL, THE Image_Pipeline SHALL accept the URL only if the Cloudinary_URL_Check passes.
8. THE Image_Pipeline SHALL NOT send the Seller_JWT, Admin_JWT or Order_Token to Cloudinary.
9. THE Frontend SHALL NOT contain a Cloudinary API key or API secret.

### Requirement 8: Add products, 1 to 20 at once

**User Story:** As a Seller, I want to add several products in one go, so that I can fill my catalog quickly.

#### Acceptance Criteria

1. WHEN the Seller picks one or more photos on `/app/products/new`, THE Frontend SHALL show one row per photo with name, asking price, optional floor price and description.
2. THE Frontend SHALL show "N of 20 used" based on the Seller's current product count.
3. WHILE the Seller holds 20 products, THE Frontend SHALL disable adding and explain the limit.
4. WHEN the Seller picks more photos than the remaining product slots, THE Frontend SHALL reject the extra photos and say how many slots remain.
5. WHEN every row has a valid Cloudinary URL and valid fields, THE API_Client SHALL call `POST /api/v1/seller/products` for one row and `POST /api/v1/seller/products/batch` for two or more rows.
6. THE Frontend SHALL convert price text to kobo with the Naira_Parser.
7. IF a price is above the Beta_Cap, THEN THE Frontend SHALL show a message that names ₦50,000, and THE add-product form SHALL state the cap before the Seller types a price.
8. THE floor price field SHALL state that buyers never see the floor price, and WHEN the floor price is left empty, THE Frontend SHALL leave the floor price out of the request so that the API sets it equal to the asking price.
9. IF the batch request is rejected with an error that names an item index, THEN THE Frontend SHALL show the error on that row, keep the uploaded URLs and let the Seller fix and resend.
10. WHEN the Seller chooses "Save as Draft", THE Frontend SHALL send `active: false`.
11. WHEN the Seller chooses "Save and Share" and the save succeeds, THE Frontend SHALL open the Share_Sheet for the saved products.
12. WHERE a control needs AI (title from photo, caption regeneration, haggling to the floor price), THE Frontend SHALL render the control with the Coming_Soon_Marker.
13. THE Frontend SHALL hold the floor price only in seller-only types (`SellerProduct` and the seller product form types).

### Requirement 9: All products page

**User Story:** As a Seller, I want to browse and select my products, so that I can edit and share them.

#### Acceptance Criteria

1. WHEN the Seller opens `/app/products`, THE Frontend SHALL call `GET /api/v1/seller/products` and list the products with image, name and asking price.
2. WHEN the Seller types in the search box, THE Frontend SHALL filter the loaded products by name in the browser, ignoring letter case.
3. THE Frontend SHALL offer the filters All, Active and Hidden and SHALL NOT offer an "In Escrow" filter.
4. WHEN the Seller selects products, THE Frontend SHALL show the selection count and offer a select-all action.
5. WHERE Requirement 21 is built, THE Frontend SHALL enable bulk share for the selected products, and WHERE Requirement 21 is not built, THE Frontend SHALL render the bulk share action with the Coming_Soon_Marker.
6. WHEN the Seller has no products, THE Frontend SHALL show an empty state with a link to `/app/products/new`.

### Requirement 10: Edit and hide a product

**User Story:** As a Seller, I want to change or hide a product, so that my listings stay correct.

#### Acceptance Criteria

1. WHEN the Seller opens `/app/products/:id`, THE Frontend SHALL load the product and show the editable fields, including the floor price.
2. WHEN the Seller saves valid changes, THE API_Client SHALL call `PUT /api/v1/seller/products/{id}` and THE Frontend SHALL show a success message.
3. WHEN the Seller toggles hide or show, THE API_Client SHALL send the new `active` value in the update request.
4. IF the update returns a validation error, THEN THE Frontend SHALL show the message next to the field or form.
5. IF the product is not found, THEN THE Frontend SHALL show a not-found state.

### Requirement 11: Sticker, caption and single product share

**User Story:** As a Seller, I want a branded photo and a ready caption, so that I can share a product to WhatsApp in one tap.

#### Acceptance Criteria

1. WHEN the Seller opens the Share_Sheet for a product, THE Frontend SHALL draw the Sticker_Label in a bottom corner of the product photo on a canvas, loading Cloudinary images with `crossOrigin="anonymous"`.
2. THE Frontend SHALL define the Sticker_Label once as a constant with the value "Pay Safe with Kiosq".
3. THE Frontend SHALL build the caption from a template using the product name, the asking price through the Naira_Formatter, and the link `<origin>/p/<productId>`.
4. THE Frontend SHALL NOT draw or write the floor price, a PIN or any token on the sticker, the caption or the link.
5. WHERE the browser supports `navigator.canShare({files})`, THE Frontend SHALL share the image and caption with the Web Share API.
6. WHERE the browser does not support sharing files, THE Frontend SHALL download the image and open `https://wa.me/?text=<encoded caption and link>`.
7. IF the canvas cannot be exported, THEN THE Frontend SHALL share the caption and link without the image and tell the Seller.
8. THE Frontend SHALL render "Regenerate caption" with the Coming_Soon_Marker.

### Requirement 12: Public product page and owner view

**User Story:** As a Buyer, I want a clear product page, so that I can decide to buy safely. As a Seller, I want to see my own product page with my actions.

#### Acceptance Criteria

1. WHEN a visitor opens `/p/:productId`, THE Frontend SHALL call `GET /api/v1/products/{id}` and show the photo, name, description, price through the Naira_Formatter, store name and a plain-words explanation of escrow.
2. WHEN a Seller_JWT exists, THE Frontend SHALL call `GET /api/v1/seller/products` and show the Owner_View only IF the response contains the product id.
3. IF the Seller product request fails, THEN THE Frontend SHALL show the buyer view.
4. THE Frontend SHALL NOT decide the Owner_View by decoding the Seller_JWT.
5. THE Frontend SHALL render "Make an offer" disabled with the Coming_Soon_Marker and SHALL NOT use an AI persona name.
6. THE Frontend SHALL NOT show a "More from this seller" section.
7. IF the product is not found, THEN THE Frontend SHALL show a not-found state.
8. THE Frontend SHALL NOT show seller email, phone, bank details or id on the buyer view.
9. THE Frontend SHALL hide rating, orders fulfilled, stock count, material table and location, or render them with the Coming_Soon_Marker labelled "Sample".

### Requirement 13: Buyer checkout sheet

**User Story:** As a Buyer, I want to enter my details and pay, so that my money is held in escrow.

#### Acceptance Criteria

1. WHEN the Buyer taps "Buy", THE Frontend SHALL open a sheet that asks for name, Nigerian phone and delivery address, and SHALL NOT ask for an email.
2. THE sheet SHALL show the item price, the "Kiosq fee" line and the total through the Naira_Formatter, and WHEN the Buyer fee is 0, THE sheet SHALL show "Kiosq fee: ₦0".
3. THE sheet SHALL NOT show the seller fee.
4. WHEN the Buyer submits valid details, THE API_Client SHALL call `POST /api/v1/orders` with the product id and the three fields, and SHALL NOT send a price, fee or state.
5. WHEN the order is created, THE Frontend SHALL store the Order_Token under `kiosq.order.<orderId>` before any other request.
6. WHEN the Order_Token is stored, THE API_Client SHALL call `POST /api/v1/orders/{id}/pay` and THE Frontend SHALL send the browser to the returned checkout link.
7. THE Frontend SHALL show "Save your receipt link" with copy and share-to-self actions before the browser leaves for the checkout link, and SHALL explain that the Receipt_Link is the Buyer's backup.
8. IF the API returns `ORDER_LIMIT_EXCEEDED`, THEN THE Frontend SHALL show a message that names ₦50,000.
9. IF the payment start returns `PAYMENT_INITIATION_UNAVAILABLE`, THEN THE Frontend SHALL show an error with a retry action and keep the order.
10. THE Frontend SHALL NOT put a payment provider key in the browser.

### Requirement 14: Order token storage and receipt link

**User Story:** As a Buyer, I want my order access to survive leaving for payment and returning, so that I can always see my order.

#### Acceptance Criteria

1. WHEN the Order_Page loads, THE Frontend SHALL read a token from the URL fragment `#t=` or the query `?t=`, save the token to localStorage under `kiosq.order.<orderId>` and call `history.replaceState` to remove the token from the address bar, before any API request.
2. WHEN the Frontend generates a Receipt_Link, THE Frontend SHALL put the token only in the URL fragment as `<origin>/orders/<id>#t=<token>` and SHALL NOT generate a `?t=` link.
3. FOR ALL order ids and tokens, reading the token from a generated Receipt_Link SHALL return the original token (round-trip property).
4. THE Frontend SHALL NOT log the Order_Token, show the Order_Token as text, or send the Order_Token to Cloudinary, Flutterwave or any host other than the API origin.
5. WHEN the order reaches PAID_OUT, REFUNDED, EXPIRED or CANCELLED and the Buyer has no open action, THE Frontend SHALL delete the stored Order_Token.
6. THE Order_Page SHALL include `<meta name="robots" content="noindex">` and send `Referrer-Policy: no-referrer`.
7. WHEN the Buyer copies the Receipt_Link, THE Frontend SHALL warn the Buyer to share the link only with themselves, for example by WhatsApp "message yourself".

### Requirement 15: Order page and buyer actions

**User Story:** As a Buyer, I want to see my order status and act on it, so that I stay in control until I am satisfied.

#### Acceptance Criteria

1. WHILE the order request is loading, THE Order_Page SHALL show "Checking your payment".
2. IF the order request returns 503, THEN THE Order_Page SHALL show a retry action.
3. THE Order_Page SHALL show a status chip and the milestones Paid, Dispatched, Delivered and Released.
4. WHEN the order is DELIVERED, THE Order_Page SHALL show the inspection deadline.
5. WHILE the order state is PAID or DISPATCHED and the Order_Token is valid, THE Order_Page SHALL show the delivery PIN card with "Give this PIN to the delivery person only when you have your item".
6. WHILE the order state is not PAID or DISPATCHED, THE Order_Page SHALL NOT show the delivery PIN.
7. THE Order_Page SHALL show the item price, the "Kiosq fee" line and the total through the Naira_Formatter, and WHEN the Buyer fee is 0, THE Order_Page SHALL show "Kiosq fee: ₦0".
8. THE Order_Page SHALL NOT show the seller fee, a bank account number, a waybill, a tracking number or a delivery fee.
9. WHEN the order is DELIVERED, THE Order_Page SHALL offer "Confirm delivery and release funds".
10. WHILE the order is DELIVERED and the inspection deadline has not passed, THE Order_Page SHALL offer "Report an issue".
11. WHEN the Buyer opens "Report an issue", THE Order_Page SHALL show the return rules first: the Buyer pays return transport and the item must come back unbroken and in original condition.
12. THE report form SHALL offer the reasons "Not delivered or delayed", "Not as described", "Damaged" and "Something else".
13. WHEN the reason is not "Not delivered or delayed", THE report form SHALL require at least one photo, uploaded through the Image_Pipeline.
14. IF the API returns `INSPECTION_WINDOW_CLOSED`, THEN THE Order_Page SHALL tell the Buyer the window has closed and remove the report action.
15. IF the API returns `PHOTOS_REQUIRED`, THEN THE Order_Page SHALL ask for photos.
16. WHILE the order state is RELEASABLE, THE Order_Page SHALL show "Waiting for payout" for the Seller side of the deal and "Released after you confirm or after 24 hours with no issue" as the release rule.
17. WHEN the order is in a final state, THE Order_Page SHALL show that final state in plain words.

### Requirement 16: Get back into your order

**User Story:** As a Buyer who lost my order access, I want to recover it with my phone number, so that I can continue.

#### Acceptance Criteria

1. IF the Order_Token is missing or the API rejects the Order_Token, THEN THE Order_Page SHALL show "Get back into your order" with a phone field.
2. WHEN the Buyer submits the phone, THE API_Client SHALL call `POST /api/v1/orders/{id}/recover-token`, THE Frontend SHALL store the returned token like any Order_Token and THE Order_Page SHALL reload the order.
3. IF recovery returns 403, THEN THE Frontend SHALL show one message for every refusal, "We could not match that phone number", without saying whether the order state or the phone was the cause.
4. WHILE the order is PAID or DISPATCHED, THE recovery screen SHALL explain that phone recovery is not available and that the saved Receipt_Link is the way back in.
5. IF the Order_Token was rejected, THEN THE Order_Page SHALL say the old link may have been replaced and allow the Buyer to recover again.
6. IF recovery returns 429, THEN THE Frontend SHALL show "Too many tries, wait a minute" and SHALL NOT retry.

### Requirement 17: Seller transactions page

**User Story:** As a Seller, I want a list of my orders, so that I can find and open each one.

#### Acceptance Criteria

1. WHEN the Seller opens `/app/orders`, THE Seller_Order_List SHALL call `GET /api/v1/seller/orders` and show each order with its product thumbnail, product name, state badge, total through the Naira_Formatter and date.
2. WHERE an order has no `productImageUrl`, THE Seller_Order_List SHALL show a placeholder image.
3. WHEN the Seller picks a status filter, THE Seller_Order_List SHALL filter the loaded orders in the browser.
4. THE Seller_Order_List SHALL NOT show total sales, dispute rate or total paid out.
5. WHILE an order is RELEASABLE, THE Seller_Order_List SHALL label the order "Waiting for payout".
6. WHEN the Seller taps an order, THE Frontend SHALL navigate to `/app/orders/:id`.

### Requirement 18: Seller order detail, dispatch and PIN entry

**User Story:** As a Seller, I want to dispatch an order and confirm delivery with the PIN, so that the inspection window starts.

#### Acceptance Criteria

1. WHEN the Seller opens `/app/orders/:id`, THE Frontend SHALL call `GET /api/v1/seller/orders/{id}` and show buyer name, phone, delivery address, state, total and the payout amount through the Naira_Formatter.
2. THE Frontend SHALL NOT show the delivery PIN, the Order_Token or the payment reference on any seller screen.
3. WHILE the order is PAID, THE Frontend SHALL offer dispatch with the choices "I am delivering", "Someone I trust" and "Courier", and an optional packed-item photo uploaded through the Image_Pipeline.
4. WHEN the Seller submits dispatch, THE API_Client SHALL call `POST /api/v1/seller/orders/{id}/dispatch` with `deliveryMethod` and the optional `packedPhotoUrl`.
5. WHILE the order is DISPATCHED, THE Frontend SHALL show a 4-digit PIN input and explain that the delivery person gets the PIN from the Buyer and passes the PIN to the Seller.
6. WHEN the Seller submits the PIN, THE API_Client SHALL call `POST /api/v1/seller/orders/{id}/deliver` and THE Frontend SHALL show the inspection deadline from the response.
7. IF the API returns `PIN_INCORRECT`, THEN THE Frontend SHALL show "That PIN is not right" and clear the input.
8. IF the API returns `ORDER_LOCKED` or the order has `pinLocked` true, THEN THE Frontend SHALL show that the order is locked after 5 wrong tries, disable the PIN input and say that Kiosq support must unlock the order.
9. IF the API returns 429, THEN THE Frontend SHALL show "Too many tries, wait a minute" and SHALL NOT retry.
10. THE Frontend SHALL NOT provide a delivery person page or link.

### Requirement 19: Seller profile and payout details

**User Story:** As a Seller, I want to add my store and bank details when I am ready, so that I can be paid without blocking my sales.

#### Acceptance Criteria

1. WHEN the Seller opens `/app/profile`, THE Frontend SHALL call `GET /api/v1/seller/profile` and show store name, WhatsApp number and payout bank details.
2. WHEN the Seller saves valid changes, THE API_Client SHALL call `PUT /api/v1/seller/profile` and THE Frontend SHALL show a success message.
3. THE Frontend SHALL allow the Seller to add products and share links while payout bank details are empty.
4. WHILE the Seller has a RELEASABLE order and no payout bank details, THE Frontend SHALL show a reminder to add bank details on `/app` and `/app/profile`.
5. IF the API returns a validation error, THEN THE Frontend SHALL show the message next to the field.

### Requirement 20: Admin payouts and disputes

**User Story:** As the Admin, I want to pay sellers and resolve disputes, so that escrow completes correctly.

#### Acceptance Criteria

1. WHEN the Admin submits valid details on `/admin/login`, THE API_Client SHALL call `POST /api/v1/auth/admin/login` and THE Frontend SHALL store the Admin_JWT in sessionStorage only.
2. WHEN the Admin opens `/admin`, THE Frontend SHALL show the payout queue with payout amount, seller fee and the Seller's bank details, and the dispute list.
3. WHEN the Admin marks a payout paid, THE Frontend SHALL ask for confirmation, then call the mark-paid endpoint with only `transferReference`.
4. WHILE a money-moving request is in progress, THE Frontend SHALL disable the submit control so that one click sends one request.
5. IF the API returns `TRANSFER_REFERENCE_CONFLICT`, THEN THE Frontend SHALL show that the reference is already used.
6. WHEN the Admin resolves a dispute with REFUND, THE Frontend SHALL ask for confirmation and require a refund transfer reference.
7. WHEN the Admin resolves a dispute with RELEASE, THE Frontend SHALL ask for confirmation and send no transfer reference.
8. IF the API returns `DISPUTE_ALREADY_RESOLVED`, THEN THE Frontend SHALL show that the dispute is already resolved and refresh the list.
9. WHEN an order has `pinLocked`, THE Frontend SHALL offer an unlock-PIN action to the Admin, after confirmation.
10. WHEN the Admin logs out or the tab closes, THE Frontend SHALL clear the Admin_JWT.

### Requirement 21: Bulk share (P2)

**User Story:** As a Seller, I want to share several products as one collage, so that I can post my stock to WhatsApp quickly.

#### Acceptance Criteria

1. WHEN the Seller selects 1 product for bulk share, THE Frontend SHALL start the single-product share flow of Requirement 11.
2. WHEN the Seller selects 2 products, THE Frontend SHALL draw a 2-panel split on a canvas.
3. WHEN the Seller selects 3 products, THE Frontend SHALL draw 1 large tile and 2 small tiles.
4. WHEN the Seller selects 4 products, THE Frontend SHALL draw a 2x2 grid.
5. THE Frontend SHALL NOT repeat a photo to fill an empty slot.
6. WHEN the Seller selects more than 4 products, THE Frontend SHALL ask the Seller to trim the selection to 4 or offer a random pick of 4.
7. THE Frontend SHALL load Cloudinary images with `crossOrigin="anonymous"` and export the collage as JPEG or WebP under 1 MB.
8. THE Frontend SHALL share the collage as the first image with the general caption attached to the collage.
9. THE Frontend SHALL NOT draw the floor price, a PIN or a token on the collage.
10. WHERE the browser supports `navigator.canShare({files})`, THE Frontend SHALL share with the Web Share API, and WHERE the browser does not, THE Frontend SHALL download the collage and open `https://wa.me/?text=<encoded caption and link>`.

### Requirement 22: Coming Soon screens and controls (P2)

**User Story:** As a visitor, I want to see what Kiosq will offer, so that the product feels complete without misleading me.

#### Acceptance Criteria

1. THE Coming_Soon_Marker SHALL set `aria-disabled="true"` on the control, remove the control from action focus and label the control "Coming Soon".
2. WHEN a user taps a Coming_Soon_Marker control, THE Frontend SHALL do nothing and make no network call.
3. THE Frontend SHALL provide the route `/p/:productId/offer` showing a disabled negotiation screen with the Coming_Soon_Marker, with disabled inputs and send buttons.
4. THE Frontend SHALL use neutral wording such as "Price chat" and SHALL NOT use an AI persona name.
5. THE Frontend SHALL label any figure that looks like data inside a Coming Soon area "Sample" or remove the figure.
6. WHERE the Frontend shows a buyer chat with an escrow officer or a "Share entire catalog" link, THE Frontend SHALL render the element with the Coming_Soon_Marker.

### Requirement 23: Backend change D-004, product image in the order list

**User Story:** As a Seller, I want order thumbnails, so that I recognise orders by the item photo.

#### Acceptance Criteria

1. WHEN the API handles `GET /api/v1/seller/orders`, THE API SHALL include `productImageUrl` in each `SellerOrderSummary`, and omit the field WHEN the product image is missing.
2. THE API SHALL NOT add the floor price, the delivery PIN, the Order_Token or the payment reference to `SellerOrderSummary`.
3. THE Frontend SHALL add `productImageUrl?: string` to `SellerOrderSummary` in `src/types/api.ts`.
4. THE existing backend tests for the seller order list SHALL be extended to check `productImageUrl` and the absence of the excluded fields.

### Requirement 24: Security headers on Vercel

**User Story:** As the founder, I want browser hardening on the deployed app, so that token theft through XSS is harder.

#### Acceptance Criteria

1. THE Vercel configuration SHALL send a `Content-Security-Policy` with `default-src 'self'`, `script-src 'self'`, `img-src 'self' data: blob: https://res.cloudinary.com`, `connect-src 'self' <API origin> https://api.cloudinary.com`, `font-src 'self'`, `frame-ancestors 'none'`, `base-uri 'none'` and `form-action 'self'`.
2. THE Vercel configuration SHALL send `Referrer-Policy: strict-origin-when-cross-origin` on all pages, and `Referrer-Policy: no-referrer` on `/orders/*`.
3. THE Vercel configuration SHALL send `X-Content-Type-Options: nosniff` and a `Permissions-Policy` that allows only camera.
4. WHERE `style-src 'unsafe-inline'` is needed, THE Vercel configuration SHALL allow it for styles only and not for scripts.
5. THE Vercel configuration SHALL serve single-page routes through `index.html` and exclude the `stitch_kiosq_whatsapp_commerce_platform` folder from the build output.

### Requirement 25: Tests and build checks

**User Story:** As a developer, I want a few focused tests and a clean build, so that money and token handling stay correct.

#### Acceptance Criteria

1. THE Frontend SHALL include tests for the Naira_Formatter and Naira_Parser, including the round-trip property of Requirement 2.
2. THE Frontend SHALL include tests for Order_Token storage, Receipt_Link generation and fragment and query reading, including the round-trip property of Requirement 14.
3. THE Frontend SHALL include tests for the Cloudinary_URL_Check, including a URL from a different cloud name and a non-https URL.
4. WHEN `pnpm lint` runs, THE Frontend SHALL report no errors.
5. WHEN `pnpm build` runs, THE Frontend SHALL compile with no TypeScript errors.
6. THE file `src/types/api.ts` SHALL contain types for the auth, profile and product request and response bodies that the Frontend sends and receives.
