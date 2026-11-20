# Implementation Plan: 03-mvp-web-frontend

## Overview

Build the Kiosq web Frontend in `frontend/kiosq/` (React 19, TypeScript, Vite, Tailwind v4, React Router, pnpm) plus the small backend change D-004. Code first, tests last: every test-writing task sits in group 7 "Deferred tests", after all code tasks. P1 screens come first, P2 (Requirements 21 and 22) after the admin and hardening groups.

Working rules for every code task:

- Do not write or run test suites. The check for a frontend task is `pnpm lint` and `pnpm build` (tsc), run in `frontend/kiosq/`. The check for the backend task is `./mvnw -o -q compile` in `backend/kiosq/`.
- Agents share one working tree. Each task owns the files it names and edits no others. Foundation tasks install dependencies, set up config, theme, `App.tsx` routes and `src/types/api.ts`, so later tasks only create or replace their own page and component files.
- The App shell task (1.12) creates a stub file for every page in the route table. Later page tasks replace their own stub and never touch `App.tsx`.
- Property tests are required (the design does not call them optional) but live only in group 7.

## Tasks

- [ ] 1. Foundations (Requirements 1 to 3)
  - [ ] 1.1 Install dependencies and configure build tooling
    - Run `pnpm add react-router` and `pnpm add -D tailwindcss @tailwindcss/vite vitest fast-check` in `frontend/kiosq/`.
    - Modify `vite.config.ts`: add the `@tailwindcss/vite` plugin and a `test` block (node environment, `src/**/*.test.ts`).
    - Modify `package.json`: add the script `"test": "vitest --run"`.
    - Modify `eslint.config.js`: add `no-restricted-globals` for `fetch` (switched off only for `src/api/client.ts`), `no-eval`, a `no-restricted-syntax` rule against the `dangerouslySetInnerHTML` JSX attribute, and `no-console` (allow `console.error`) for `src/`.
    - Create or modify `src/vite-env.d.ts` with typed `ImportMetaEnv` for `VITE_API_BASE_URL`, `VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET`.
    - Check `.env.example` lists all three variables, and add any that are missing.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 1.2, 1.3, 3.5, 3.10, 25.4, 25.5_

  - [ ] 1.2 Move and generate logo and favicon assets, update `index.html` (D-010)
    - Move `public/kiosq-logo.png` to `src/assets/logo/kiosq-logo.png` with `git mv` if tracked, otherwise `mv`.
    - Losslessly optimise it (for example `magick` with strip and maximum PNG compression, or `oxipng` if present), targeting under about 40 KB. Report the final size.
    - From `public/favicon.png`, generate `public/favicon-32.png` (32x32), `public/apple-touch-icon.png` (180x180) and `public/icon-192.png` (192x192) with `magick`, then optimise losslessly.
    - Modify `index.html`: set the title to Kiosq, add `<link rel="icon" type="image/png" sizes="32x32" href="/favicon-32.png">` and `<link rel="apple-touch-icon" href="/apple-touch-icon.png">`, add the viewport meta, and remove every reference to `faviconvite.svg` and `icons.svg`.
    - Delete `public/faviconvite.svg` and `public/icons.svg` if nothing in `src/` still uses them (search first).
    - Check: `pnpm build`.
    - _Requirements: 3.4, 3.5_

  - [ ] 1.3 Create theme tokens, fonts and font preload
    - Download the four Latin-subset `woff2` files of Plus Jakarta Sans (weights 400, 600, 700, 800) from the Fontsource distribution into `src/assets/fonts/` as `PlusJakartaSans-<weight>-latin.woff2`. Do not install a font package.
    - Replace the contents of `src/index.css` with `@import "tailwindcss"`, four `@font-face` blocks (`font-display: swap`) and the `@theme` tokens from the design (paper, card, ink, ink-soft, rule, hint, kiosq-green, trust, trust-wash, danger, danger-wash, warn, warn-wash, radii, `--font-sans`).
    - Add utilities: `.dot-grid` as an inline SVG data-URI pattern (no gradients), and `.hard-offset` (3px 3px 0 0 ink, zero blur).
    - Set the base body styles (paper background, ink text, no shadows).
    - Modify `index.html`: add `<link rel="preload" as="font" type="font/woff2" crossorigin>` for the 400 and 700 files.
    - Delete `src/App.css` if present and unused after 1.12 (leave the deletion to 1.12 if it is still imported).
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 3.1, 3.2, 3.3, 3.4, 3.5_

  - [ ] 1.4 Extend `src/types/api.ts`
    - Add the auth, profile, product input, batch, payment and recovery types listed in the design Data Models section: `RegisterRequest`, `LoginRequest`, `AdminLoginRequest`, `SellerProfile`, `SellerAuthResponse`, `AdminProfile`, `AdminAuthResponse`, `UpdateProfileRequest`, `ProductInput`, `BatchProductsRequest`, `InitiatePaymentResponse`, `RecoverTokenRequest`, `RecoverTokenResponse`, `DisputeReason`.
    - Change `ReportIssueRequest.reason` to `DisputeReason`.
    - Add `productImageUrl?: string` to `SellerOrderSummary`, and keep `SellerOrderDetail` compatible.
    - Remove the "No auth DTOs exist in the backend yet" comment.
    - Keep the floor price only in `SellerProduct` and `ProductInput`, and the PIN only in `OrderView`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 8.13, 23.3, 25.6_

  - [ ] 1.5 Create `lib/config.ts` and `lib/money.ts`
    - `src/lib/config.ts`: `BETA_CAP_KOBO = 5_000_000`, `STICKER_LABEL = 'Pay Safe with Kiosq'`, and typed accessors for the three `VITE_*` variables.
    - `src/lib/money.ts`: `formatNaira(kobo)` (safe integers only, string math, kobo digits only when non-zero, thousands separators, ₦ symbol) and `parseNairaToKobo(text, capKobo?)` returning `{ ok: true, kobo } | { ok: false, error }`, following the design rules (strip commas, spaces and one leading ₦; reject empty, negative, non-numeric and more than 2 decimals; reject above the cap with a message that names `formatNaira(capKobo)`).
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.8, 8.6, 11.2_

  - [ ] 1.6 Create token storage and receipt link helpers
    - `src/lib/tokenStore.ts`: key constants, `createTokenStore(local, session)` with seller, admin and order getters, setters and clearers, the default `tokenStore`, and `tokenExpiresSoon(jwt)` that reads only the `exp` claim.
    - `src/lib/orderToken.ts`: `buildReceiptLink(origin, orderId, token)` (fragment only, `encodeURIComponent`) and `readTokenFromLocation(hash, search)` (fragment first, then query).
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 5.7, 14.1, 14.2, 14.3, 14.4_

  - [ ] 1.7 Create the API client, error messages and `useAsync`
    - `src/api/client.ts`: `request<T>()`, `ApiError`, `AuthMode`, `setAuthFailureHandler`. It is the only file that calls `fetch`. Bearer for seller and admin, `X-Order-Token` for order paths, `{ code, message }` parsing with status fallbacks, `NETWORK_ERROR` for thrown fetches, 401 clears the seller or admin token and calls the handler, no retries, no logging of headers or bodies. Throw a developer error when `VITE_API_BASE_URL` is missing.
    - `src/lib/errors.ts`: `messageFor(error, context?)` implementing the Error Handling table from the design.
    - `src/lib/useAsync.ts`: `useAsync(load, deps)` returning `{ state, reload }` and ignoring stale results.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.8, 1.9, 1.10, 1.11, 1.12_

  - [ ] 1.8 Create image and Cloudinary libraries
    - `src/lib/image.ts`: `ALLOWED_TYPES`, `MAX_BYTES`, `validateImageFile`, `resizeToBlob` (canvas, max 1600px, WebP or JPEG at 0.8, strips EXIF).
    - `src/lib/cloudinary.ts`: `isCloudinaryUrl(url, cloudName)` (https, exact host `res.cloudinary.com`, no credentials or port, path starts with `/<cloud>/image/upload/`), `deliveryUrl(url, width)` (inserts `f_auto,q_auto,w_<width>/`, placeholder path when the check fails), `uploadsConfigured()` and `uploadAll(jobs, onEvent)` with an XHR pool of 3, progress events, `secure_url` accepted only if `isCloudinaryUrl` passes, no Kiosq credentials sent.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 3.13, 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8, 7.9_

  - [ ] 1.9 Create typed API wrapper modules
    - Create `src/api/auth.ts` (register, login, adminLogin), `src/api/seller.ts` (dashboard, profile get and update, orders list, order detail, dispatch, deliver), `src/api/products.ts` (public product, seller list, create, batch, update), `src/api/orders.ts` (create, get, pay, confirm delivery, return rules, report issue, recover token) and `src/api/admin.ts` (payouts, mark paid, disputes, resolve, unlock PIN).
    - Each export is a one-line typed call to `request()` with the right `auth` mode and the endpoint from the design route table. These files never call `fetch`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 1.2, 5.2, 5.3, 6.1, 8.5, 9.1, 10.2, 12.1, 13.4, 13.6, 16.2, 17.1, 18.1, 18.4, 18.6, 19.1, 19.2, 20.1, 20.2, 20.3_

  - [ ] 1.10 Create primitive UI components
    - Create in `src/components/`, one per file: `Icon.tsx` (typed names with inline SVG: lock, shield, check, warning, share, copy, camera, whatsapp, chevron, plus, close, image), `Button.tsx` (primary, secondary, whatsapp, danger; `loading` disables the button; 48px height), `Card.tsx`, `Field.tsx` (48px input, label, hint, error), `Logo.tsx` (`<img>` of `src/assets/logo/kiosq-logo.png` with explicit width and height, `size` of `lg` 64px or `md` 40px), `Toast.tsx` (success is green with a check icon and words), `ComingSoon.tsx` (`aria-disabled`, `inert`, "Coming Soon" pill, optional `sample` label, click does nothing).
    - Every interactive control has a touch target of at least 44px.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 3.1, 3.2, 3.3, 3.6, 3.10, 3.11, 3.12, 20.4, 22.1, 22.2_

  - [ ] 1.11 Create state, overlay and display components
    - Create in `src/components/`: `LoadingState.tsx`, `EmptyState.tsx`, `ErrorState.tsx` (uses `messageFor`, "Try again" button), `Sheet.tsx` (dialog with focus handling, Escape and close button), `ConfirmDialog.tsx`, `StatusBadge.tsx` (state to words, colour and icon, as in the design), `MoneyLines.tsx` (always Item, "Kiosq fee" and Total, shows "Kiosq fee: ₦0" when the fee is 0, no seller fee prop), `ProductImage.tsx` (`deliveryUrl`, `srcSet`, `loading="lazy"` except the first image, fixed aspect box) and `DevConfigError.tsx`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 1.12, 3.7, 3.8, 3.9, 3.13, 7.4, 13.2, 15.7, 17.5_

  - [ ] 1.12 Create the App shell, route table and page stubs
    - Rewrite `src/main.tsx` (`BrowserRouter`, `index.css`) and `src/App.tsx` with the full route table from Requirement 1.1 plus `/p/:productId/offer` and a not-found route. `App.tsx` registers the auth-failure handler (401 navigates to `/login` or `/admin/login`), shows `DevConfigError` when `VITE_API_BASE_URL` is missing and wraps routes in an error boundary that logs only `error.message`.
    - Create `src/components/RequireSeller.tsx` and `RequireAdmin.tsx` (token presence only, never decode), `AppHeader.tsx` and `SellerTabs.tsx` (Home, Products, Orders, Profile, 48px targets, green active highlight), and `src/pages/SellerLayout.tsx` (header with `md` logo and store name, tabs, logout that clears the token and goes to `/login`, "expires soon" notice from `tokenExpiresSoon`).
    - Create `src/lib/useNoIndex.ts`.
    - Create one stub page file for every route: `LandingPage`, `SignupPage`, `LoginPage`, `SellerDashboardPage`, `ProductsPage`, `AddProductsPage`, `EditProductPage`, `SellerOrdersPage`, `SellerOrderPage`, `ProfilePage`, `ProductPage`, `OfferComingSoonPage`, `OrderPage`, `AdminLoginPage`, `AdminPage` and `NotFoundPage` in `src/pages/`. Each stub is a default-exported component that renders its name. Later tasks replace their own stub.
    - Create stub `src/components/CheckoutSheet.tsx` with the final props `{ product: PublicProductView; open: boolean; onClose: () => void }` so the product page can import it. Task 3.1 replaces the body.
    - Remove the Vite starter content and delete `src/App.css` and starter assets that are no longer imported.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 1.1, 1.7, 1.8, 1.9, 1.10, 1.12, 1.13, 1.14, 5.6, 5.7_

- [ ] 2. Seller path (Requirements 4 to 12, 17 to 19, 23)
  - [ ] 2.1 Build the landing page
    - Replace `src/pages/LandingPage.tsx`: `lg` logo centred near the top, purpose, three plain escrow steps, allowed trust lines, links to `/signup` and `/login`. No invented numbers or testimonials. Teasers for out-of-MVP features use `ComingSoon`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 3.11, 3.12, 4.1, 4.2, 4.3, 4.4_

  - [ ] 2.2 Build signup and login pages
    - Replace `src/pages/SignupPage.tsx` (fullName, storeName, email, whatsappPhone, password; no bank details; stores the JWT with `tokenStore.setSeller` and goes to `/app`) and `src/pages/LoginPage.tsx` (identifier and password; 401 shows "Wrong details, try again"; 429 shows the wait message). Both show the `lg` logo and show validation messages beside the form.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 5.1, 5.2, 5.3, 5.4, 5.5_

  - [ ] 2.3 Build the seller dashboard
    - Replace `src/pages/SellerDashboardPage.tsx`: load dashboard, profile, products and orders in parallel; greeting with the store name; four number cards straight from the dashboard response ("In escrow", "Waiting for payout", "Orders waiting for a PIN", "Deals completed"); latest 4 products and orders with links; bank-details reminder when `availablePayoutKobo > 0` and the profile has no bank details; views, offers, growth chart, AI assistant card and catalog link in `ComingSoon` with "Sample" labels; error state with retry.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 19.4_

  - [ ] 2.4 Build the profile page
    - Replace `src/pages/ProfilePage.tsx`: load the profile, edit fullName, storeName, whatsappPhone and the three bank fields (all sent or all left out), save with `PUT`, show a success toast and field errors, and show the bank reminder when `availablePayoutKobo > 0` and bank details are empty.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 19.1, 19.2, 19.3, 19.4, 19.5_

  - [ ] 2.5 Build the photo picker and upload hook
    - Create `src/lib/useImageUploads.ts` (validate, resize, upload with `uploadAll`, per-photo progress and failed state, retry of failed photos only) and `src/components/PhotoPicker.tsx` (file input, previews with `URL.createObjectURL` revoked on removal, progress, retry). Show `DevConfigError` and disable the picker when Cloudinary env vars are missing.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8_

  - [ ] 2.6 Build sticker, caption and the single-product Share sheet
    - Create `src/lib/share.ts`: `productLink`, `buildCaption` (name, asking price through `formatNaira`, link only), `renderSticker` (`crossOrigin="anonymous"`, `STICKER_LABEL` pill in the bottom-right corner), `shareProduct` (Web Share with files, else download plus `https://wa.me/?text=` with the encoded caption and link, else caption only when the canvas fails; cancel is not an error).
    - Create `src/components/ShareSheet.tsx` with props `{ products: SellerProduct[]; open: boolean; onClose: () => void }`: sticker preview, editable caption, green "Share to WhatsApp" button, outcome messages, and "Regenerate caption" in `ComingSoon`. The floor price never reaches the sticker, caption or link.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6, 11.7, 11.8_

  - [ ] 2.7 Build the add products page
    - Create `src/components/ProductRow.tsx` and replace `src/pages/AddProductsPage.tsx`: "N of 20 used", limit handling and extra-photo rejection, one row per photo (name, asking price, optional floor price, description), cap note naming ₦50,000, floor price hint, upload then save (`POST /seller/products` for one row, `/batch` for two or more, `floorPriceKobo` left out when empty), per-row error from `products[<i>].` messages keeping uploaded URLs, "Save as Draft" sends `active: false`, "Save and Share" opens `ShareSheet`, AI controls in `ComingSoon`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, 8.9, 8.10, 8.11, 8.12, 8.13_

  - [ ] 2.8 Build the all products page
    - Replace `src/pages/ProductsPage.tsx`: list with image, name and asking price, case-insensitive name search in the browser, filters All, Active and Hidden (no "In Escrow"), selection count and select-all, "Share selected" rendered with `ComingSoon` (task 6.1 enables it), empty state linking to `/app/products/new`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6_

  - [ ] 2.9 Build the edit product page
    - Replace `src/pages/EditProductPage.tsx`: load the seller list and find the id, not-found state, editable name, description, asking price, floor price and Active switch, save with `PUT /seller/products/{id}` keeping the existing `imageUrl`, success message and field errors.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 10.1, 10.2, 10.3, 10.4, 10.5_

  - [ ] 2.10 Build the public product page with owner view
    - Replace `src/pages/ProductPage.tsx`: load the public product (photo, name, description, `formatNaira` price, store name, escrow explanation card, `md` logo), not-found state, "Make an offer" in `ComingSoon`, no seller email, phone, bank or id, no rating, stock, material or location (or "Sample" in `ComingSoon`), no "More from this seller". When a seller token exists, load `GET /seller/products` and show the Owner_View (Edit and Share, using `ShareSheet`) only if the list contains the id; on failure show the buyer view. The Buy button opens `CheckoutSheet`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 12.8, 12.9_

  - [ ] 2.11 Build the seller orders list
    - Replace `src/pages/SellerOrdersPage.tsx`: rows with thumbnail (placeholder when `productImageUrl` is missing), product name, `StatusBadge`, `formatNaira(totalKobo)` and date; browser-side status filters (All, Waiting for PIN, Paid, Delivered, Waiting for payout, Paid out, Issues); RELEASABLE labelled "Waiting for payout"; no totals or rate cards; rows link to `/app/orders/:id`.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 17.1, 17.2, 17.3, 17.4, 17.5, 17.6_

  - [ ] 2.12 Build the seller order detail with dispatch and PIN entry
    - Replace `src/pages/SellerOrderPage.tsx`: buyer name, phone, address, state, total and "You receive" payout; no PIN, token or payment reference; PAID shows dispatch with "I am delivering", "Someone I trust" and "Courier" and an optional packed-item photo through `PhotoPicker`; DISPATCHED shows a 4-digit PIN input with the explanation text, handles `PIN_INCORRECT` (clear input), `ORDER_LOCKED` or `pinLocked` (disable input, support message) and 429; shows the inspection deadline after delivery; no delivery person page.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 18.1, 18.2, 18.3, 18.4, 18.5, 18.6, 18.7, 18.8, 18.9, 18.10_

  - [ ] 2.13 Backend: add `productImageUrl` to `SellerOrderSummary` (D-004)
    - Modify `backend/kiosq/src/main/java/com/kiosq/order/dto/SellerOrderSummary.java`: add the final record component `String productImageUrl` (NON_NULL already applies) and update the Javadoc.
    - Modify `backend/kiosq/src/main/java/com/kiosq/order/repository/SellerOrderQueryRepository.java`: add `p.image_url` to `LIST_SQL` and pass `rs.getString("image_url")` as the new last constructor argument in `findVisible`.
    - Update the three existing tests that construct `SellerOrderSummary` only as far as needed to compile (extra constructor argument): `ResponseSecretsPropertyTest`, `SerialisationConventionsPropertyTest` and `SellerOrderQueryPropertyTest` if it constructs the record. New assertions go in task 7.9.
    - Check: `./mvnw -o -q compile` and `./mvnw -o -q test-compile` in `backend/kiosq/`. Do not run tests.
    - _Requirements: 23.1, 23.2_

- [ ] 3. Buyer path (Requirements 13 to 16)
  - [ ] 3.1 Build the receipt link card and checkout sheet (D-009)
    - Create `src/components/ReceiptLinkCard.tsx` ("Save your receipt link", Copy and Share to myself, warning to share only with yourself, explanation that it is the backup, stronger wording for PAID and DISPATCHED).
    - Replace the stub `src/components/CheckoutSheet.tsx`, keeping its props. Details step: name, Nigerian phone, delivery address, no email, item price only with the note that the Kiosq fee and total appear before paying. Submit calls `POST /orders` with `{ productId, buyerName, buyerPhone, deliveryAddress }`, stores the token with `tokenStore.setOrder` before any other request, then calls `GET /orders/{id}`. Review step: `MoneyLines` from the order, `ReceiptLinkCard` built with `buildReceiptLink`, and "Continue to payment", which calls `POST /orders/{id}/pay` and goes to `checkoutLink` with `window.location.assign`. A failed GET shows an error with retry of the GET only and hides Continue. `PAYMENT_INITIATION_UNAVAILABLE` retries only the pay call. `ORDER_LIMIT_EXCEEDED` names ₦50,000.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 13.7, 13.8, 13.9, 13.10, 14.7_

  - [ ] 3.2 Build the report an issue sheet
    - Create `src/components/ReportIssueSheet.tsx`: load `GET .../return-rules` and show the rules first, reasons "Not delivered or delayed", "Not as described", "Damaged" and "Something else" mapped to `DisputeReason`, optional note, photos through `PhotoPicker` required for every reason except not delivered, send `{ reason, note, photoUrls }`, handle `INSPECTION_WINDOW_CLOSED` and `PHOTOS_REQUIRED` messages, and signal the parent to remove the report action when the window is closed.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 15.10, 15.11, 15.12, 15.13, 15.14, 15.15_

  - [ ] 3.3 Build the recover access component
    - Create `src/components/RecoverAccess.tsx`: "Get back into your order" with a phone field, call `POST /orders/{id}/recover-token`, store the returned token with `tokenStore.setOrder` and call an `onRecovered` callback; any 403 shows "We could not match that phone number"; 429 shows the wait message with no retry; explains that phone recovery is unavailable in PAID or DISPATCHED when the state is known; adds the "old link may have been replaced" text when the token was rejected.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 16.1, 16.2, 16.3, 16.4, 16.5, 16.6_

  - [ ] 3.4 Build the order page
    - Create `src/components/Milestones.tsx` (Paid, Dispatched, Delivered, Released) and `src/components/PinCard.tsx` (shown only for PAID or DISPATCHED with a PIN present; never logged or put in a URL).
    - Replace `src/pages/OrderPage.tsx`: on mount read the token with `readTokenFromLocation`, save it, call `history.replaceState` to strip it, then set a ready flag before the first request; `useNoIndex`; `md` logo; "Checking your payment" while loading; retry on 503; "We have not confirmed your payment yet" with a manual "Check again" for CREATED; `StatusBadge`, `Milestones`, `PinCard`, `MoneyLines`; DELIVERED shows the inspection deadline, "Confirm delivery and release funds" and "Report an issue" (using `ReportIssueSheet`) before the deadline; RELEASABLE shows "Waiting for payout" and the release rule; plain sentences for DISPUTED and final states; `ReceiptLinkCard` in PAID and DISPATCHED; `RecoverAccess` when the token is missing or rejected; delete the stored token in final states with no open action. No seller fee, bank account, waybill, tracking number or delivery fee.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 14.1, 14.4, 14.5, 14.6, 15.1, 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 15.8, 15.9, 15.10, 15.14, 15.16, 15.17, 16.1_

- [ ] 4. Admin (Requirement 20)
  - [ ] 4.1 Build the admin login page
    - Replace `src/pages/AdminLoginPage.tsx`: `lg` logo, email and password, call `POST /auth/admin/login`, store the token with `tokenStore.setAdmin` (sessionStorage only), navigate to `/admin`, show wrong-details and wait messages.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 20.1_

  - [ ] 4.2 Build the admin page
    - Replace `src/pages/AdminPage.tsx`: payout queue (short order id, payout amount, seller fee, bank details or "No bank details yet") with a mark-paid `ConfirmDialog` that sends only `transferReference`; dispute list (reason, note, photo thumbnails through `deliveryUrl`, status) with "Refund buyer" (requires a refund transfer reference) and "Release to seller" (no reference), both confirmed first; "Unlock a PIN" card with an order id field and confirmation calling `POST /admin/orders/{id}/unlock-pin`; submit controls disabled while a request runs; handle `TRANSFER_REFERENCE_CONFLICT` and `DISPUTE_ALREADY_RESOLVED` (reload lists); logout clears the admin token.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 20.2, 20.3, 20.4, 20.5, 20.6, 20.7, 20.8, 20.9, 20.10_

- [ ] 5. Hardening (Requirement 24)
  - [ ] 5.1 Add Vercel headers, rewrite and build exclusion
    - Create `frontend/kiosq/vercel.json` with the SPA rewrite, the CSP from the design (`API_ORIGIN` placeholder, `style-src 'self'`), `X-Content-Type-Options`, `Permissions-Policy` allowing only camera, `Referrer-Policy: strict-origin-when-cross-origin` for everything except `/orders/*` (negative lookahead), and `Referrer-Policy: no-referrer` plus `X-Robots-Tag: noindex` for `/orders/*`.
    - Create `frontend/kiosq/.vercelignore` containing `stitch_kiosq_whatsapp_commerce_platform`.
    - Check: `pnpm build`.
    - _Requirements: 14.6, 24.1, 24.2, 24.3, 24.4, 24.5_

- [ ] 6. P2 tasks (Requirements 21 and 22)
  - [ ] 6.1 P2: Bulk share collage
    - Create `src/lib/collage.ts`: `layoutFor(count, size)` (2-panel split, 1 large and 2 small, 2x2 grid), `pickFour`, `renderCollage` (`crossOrigin="anonymous"`, centre crop, no repeated photo, sticker label once, JPEG or WebP under 1 MB by lowering quality then size), and `shareCollage` (1 product falls back to `shareProduct`; collage first with the general caption; Web Share or download plus `wa.me`).
    - Modify `src/components/ShareSheet.tsx`: add bulk mode with collage preview, trim list for more than 4 products and "Pick 4 for me".
    - Modify `src/pages/ProductsPage.tsx`: enable "Share selected" and open `ShareSheet` in bulk mode.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 21.1, 21.2, 21.3, 21.4, 21.5, 21.6, 21.7, 21.8, 21.9, 21.10, 9.5_

  - [ ] 6.2 P2: Coming Soon screens and controls
    - Modify `src/components/ComingSoon.tsx` if needed so the wrapped control has `aria-disabled="true"`, is removed from focus, is labelled "Coming Soon" and does nothing and makes no network call when tapped.
    - Replace `src/pages/OfferComingSoonPage.tsx`: disabled "Price chat" screen with disabled input and send button, no AI persona name, any figures labelled "Sample".
    - Modify `src/pages/SellerDashboardPage.tsx` only if the buyer chat with an escrow officer or the "Share entire catalog" link is missing a `ComingSoon` wrapper.
    - Check: `pnpm lint`, `pnpm build`.
    - _Requirements: 22.1, 22.2, 22.3, 22.4, 22.5, 22.6_

- [ ] 7. Deferred tests (Requirement 25 and design Correctness Properties)
  - [ ] 7.1 Write property test for the format shape
    - Create `src/lib/money-format.test.ts` with fast-check, at least 100 runs, tag `// Feature: 03-mvp-web-frontend, Property 1: Format shape`. Add example cases `formatNaira(0)`, `₦28,000` and `₦28,000.50`.
    - **Property 1: Format shape**
    - **Validates: Requirements 2.1, 2.2, 25.1**

  - [ ] 7.2 Write property test for the money round trip
    - Create `src/lib/money-roundtrip.test.ts`, tag `Property 2: Money round trip`, kobo from 0 to `BETA_CAP_KOBO`.
    - **Property 2: Money round trip**
    - **Validates: Requirements 2.7, 25.1**

  - [ ] 7.3 Write property test for the parser ignoring commas and spaces
    - Create `src/lib/money-parse-lenient.test.ts`, tag `Property 3: Parser ignores commas and spaces`, comparing against an independent `BigInt` computation.
    - **Property 3: Parser ignores commas and spaces**
    - **Validates: Requirements 2.3, 25.1**

  - [ ] 7.4 Write property test for invalid input rejection
    - Create `src/lib/money-parse-invalid.test.ts`, tag `Property 4: Invalid input is rejected`. Add example cases for empty, negative and 3-decimal text.
    - **Property 4: Invalid input is rejected**
    - **Validates: Requirements 2.4, 2.5, 25.1**

  - [ ] 7.5 Write property test for the cap
    - Create `src/lib/money-cap.test.ts`, tag `Property 5: Cap is enforced`. Add examples `50,000` accepted and `50,000.01` rejected.
    - **Property 5: Cap is enforced**
    - **Validates: Requirements 2.6, 25.1**

  - [ ] 7.6 Write property test for the receipt link round trip
    - Create `src/lib/receipt-link.test.ts`, tag `Property 6: Receipt link round trip and fragment only`, with tokens that include `#`, `?`, `&`, `=`, `+`, `%` and spaces.
    - **Property 6: Receipt link round trip and fragment only**
    - **Validates: Requirements 14.2, 14.3, 25.2**

  - [ ] 7.7 Write property test for token reading and storage
    - Create `src/lib/order-token.test.ts`, tag `Property 7: Token is read from fragment or query`, using an in-memory `Storage` fake with `createTokenStore`. Add examples: set then clear returns `null`, and seller and admin keys use different stores.
    - **Property 7: Token is read from fragment or query**
    - **Validates: Requirements 14.1, 25.2**

  - [ ] 7.8 Write property test for the Cloudinary URL check
    - Create `src/lib/cloudinary.test.ts`, tag `Property 8: Cloudinary URL check`, with mutations for another cloud name, a prefix cloud name, `http:`, other hosts (`res.cloudinary.com.evil.example`, `res.cloudinary.com@evil.example`), a port and a wrong path. Add a real-shaped URL example.
    - **Property 8: Cloudinary URL check**
    - **Validates: Requirements 7.7, 25.3**

  - [ ] 7.9 Extend backend tests for `productImageUrl` (D-004)
    - Modify `ResponseSecretsPropertyTest`: assert the serialised `SellerOrderSummary` contains `productImageUrl` for an order with an image, has no `productImageUrl` key when the image is null, and still contains no PIN, token, payment reference, fee or floor price names.
    - Modify `SellerOrderQueryPropertyTest`: assert each listed row's `productImageUrl()` equals the product's image URL.
    - Run only the affected tests with `./mvnw -o -q test -Dtest=ResponseSecretsPropertyTest,SellerOrderQueryPropertyTest,SerialisationConventionsPropertyTest` in `backend/kiosq/`.
    - _Requirements: 23.1, 23.2, 23.4_

- [ ] 8. Final checkpoint
  - Run once, in `frontend/kiosq/`: `pnpm lint`, `pnpm build` and `pnpm test`. Run once, in `backend/kiosq/`: `./mvnw -o -q test -Dtest=ResponseSecretsPropertyTest,SellerOrderQueryPropertyTest,SerialisationConventionsPropertyTest`. Fix any failure, then ask the user if questions arise.
  - _Requirements: 25.1, 25.2, 25.3, 25.4, 25.5, 23.4_

## Notes

- Property tests are required, not optional, because the design does not call them optional. They sit only in group 7.
- Manual checks from the design (MVP walk-through at 390px, response headers on a Vercel preview, `dist` scan for forbidden hosts) need a person and are not coding tasks.
- Replace the `API_ORIGIN` placeholder in `vercel.json` with the Render URL at deploy time.
- Wave 5 holds many tasks that each edit a different file. If agents run out of capacity, run them in any order inside the wave.

## Task Dependency Graph

```json
{
  "waves": [
    { "id": 0, "tasks": ["1.1", "1.2", "1.4", "1.5", "1.6", "2.13", "5.1"] },
    { "id": 1, "tasks": ["1.3", "1.7", "1.8"] },
    { "id": 2, "tasks": ["1.9", "1.10"] },
    { "id": 3, "tasks": ["1.11"] },
    { "id": 4, "tasks": ["1.12", "2.5", "2.6"] },
    { "id": 5, "tasks": ["2.1", "2.2", "2.3", "2.4", "2.7", "2.8", "2.9", "2.10", "2.11", "2.12", "3.1", "3.2", "3.3", "4.1", "4.2"] },
    { "id": 6, "tasks": ["3.4", "6.1", "6.2"] },
    { "id": 7, "tasks": ["7.1", "7.2", "7.3", "7.4", "7.5", "7.6", "7.7", "7.8", "7.9"] }
  ]
}
```
