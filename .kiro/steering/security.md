---
inclusion: always
---
# Security standards (API and frontend)

> **v1.1 transition.** Kiosq is moving to v1.1 (seller storefronts). The section "v1.1 changes" at the end of this file lists rules that are retired, changed or added. New v1.1 code follows that section. Existing v1.0 behaviour stays as written here until its replacement ships to production. Release rules are in release-process.md.

Wear the cybersecurity hat on every change that touches auth, tokens, uploads, user input or money. If a request conflicts with this file, say so before writing code.

## Who can call what
| Caller | Credential | Paths |
|---|---|---|
| Buyer | `X-Order-Token` header (per order) | `/api/v1/orders/**` |
| Anyone | none | `GET /api/v1/products/{id}`, `POST /api/v1/orders`, `POST /api/v1/orders/{id}/recover-token` (phone check, rate limited, blocked while PAID or DISPATCHED), `/api/v1/auth/**`, `/api/v1/webhooks/flutterwave` (signature), `/actuator/health` |
| Seller | `Authorization: Bearer <JWT>`, role SELLER | `/api/v1/seller/**` |
| Admin | `Authorization: Bearer <JWT>`, role ADMIN | `/api/v1/admin/**` |
Everything else is denied. A seller token never works on admin paths and the reverse. The seller id always comes from the JWT `sub`, never from the body, path or query.

## JWT handling (frontend)
- Send it only as `Authorization: Bearer`, only to our API origin. Never in a URL, query string, WhatsApp text or log.
- Seller JWT: localStorage key `kiosq.seller.jwt` (24h lifetime; merchants must stay signed in on their phone). Admin JWT: sessionStorage only, key `kiosq.admin.jwt` (8h, higher privilege, gone when the tab closes).
- On any 401, clear the token and go to login. On 403, show a plain "not allowed" message and do not retry.
- Never decide authorization in the UI from a decoded token. Decoding is for showing "expires soon" only. The server decides.
- Logout clears the token. There are no refresh tokens or revocation in the MVP.
- Because tokens sit in web storage, XSS is the main risk: no `dangerouslySetInnerHTML`, no `eval`, no third-party scripts except Google Analytics (see Analytics and SEO), strict CSP (below), render all user text as text.

## X-Order-Token (buyer)
- The API returns the token once, when the order is created. Keep it in localStorage under `kiosq.order.<orderId>`. The buyer leaves for Flutterwave and comes back to `/orders/<orderId>`, so it must survive a full page navigation.
- Send it only as the `X-Order-Token` header to our API. Never put it in a URL (it would leak through browser history, Referer and WhatsApp shares). The order page URL contains only the order id.
- Never log it, show it, or send it to Cloudinary, Flutterwave or any third party.
- Receipt link: the order page offers "Save your receipt link", which copies `<origin>/orders/<id>#t=<token>`. We put the token in the URL fragment because browsers never send fragments to servers, logs or the Referer header. The page also accepts `?t=<token>` for links typed by hand but never generates it (query strings reach Vercel logs). On load the page reads the token from the fragment or query, saves it to localStorage, and immediately calls `history.replaceState` to strip it from the address bar. Anyone holding a receipt link can act as the buyer, so the UI warns the buyer to share it only with themselves (for example WhatsApp "message yourself").
- Order pages send `Referrer-Policy: no-referrer`.
- Delete it when the order reaches a final state (PAID_OUT, REFUNDED, EXPIRED, CANCELLED) and the buyer has no open action.
- If the token is missing or rejected (cleared storage, another phone), the order page shows "Get back into your order": the buyer types the phone number used at checkout and the app calls `POST /api/v1/orders/{id}/recover-token`. The server compares the normalised phone, rotates the token (the old one stops working) and returns the new one once. Store it like any token. A buyer who sees their old token rejected may have been replaced by someone else, so the page says so and lets them recover again.
- Recovery is blocked (403, same body as a wrong phone) while the order is PAID or DISPATCHED, and also in RELEASABLE, PAID_OUT, REFUNDED, EXPIRED and CANCELLED. It works only in CREATED, DELIVERED and DISPUTED. This closes the hole where a seller (who sees the buyer's phone and the order id) recovers the token to read an active delivery PIN. The price: a buyer who loses their token while PAID or DISPATCHED cannot get the PIN back by phone. The receipt link is their only backup in those states, so the checkout sheet and the order page must push "Save your receipt link" hard. Later options: a one-time code to the phone, or an admin-assisted reset.
- Order and token pages must not be indexable: `<meta name="robots" content="noindex">`.

## Cloudinary and image URLs
- Upload straight from the browser with an UNSIGNED preset. Never hardcode the cloud name or preset. The frontend reads `VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET` (separate presets for dev and production). The backend reads `CLOUDINARY_CLOUD_NAME`. The preset must be locked down in Cloudinary: images only, allowed formats jpg/png/webp, max file size 5 MB, fixed folder, incoming transformation limiting width to 1600px, unique filenames, overwrite off.
- The cloud name and preset name are public config (env vars, never in code). The API key and API secret must never appear in the frontend or in the repo.
- Re-encode every image on a canvas before upload (max 1600px, JPEG or WebP at about 0.8). This also strips EXIF data such as GPS location from phone photos.
- The backend accepts only `https://res.cloudinary.com/${CLOUDINARY_CLOUD_NAME}/image/upload/...` URLs. Host alone is not enough, because res.cloudinary.com serves every Cloudinary customer. The frontend checks the same rule with `VITE_CLOUDINARY_CLOUD_NAME` before sending.
- Show uploaded images only through `<img>` with Cloudinary delivery parameters (`f_auto,q_auto,w_<width>`). Never render a URL as HTML or load it into a script.
- Drawing images on a canvas needs `crossOrigin="anonymous"` or the canvas becomes tainted and cannot be exported.

## Input handling
- The server is the authority. Client validation only gives faster feedback and must not be looser or stricter in ways that confuse users.
- Money: the UI takes naira text and converts it to integer kobo with string math (`parseNairaToKobo`). Never `parseFloat`, never floats for money, never send prices for orders. The API prices every order from the database.
- Trim text, cap lengths to the API limits, and keep the Nigerian phone format the API uses.
- Treat all API text (names, addresses, notes) as untrusted. Render as text only.

## Floor price and PIN
- The floor price exists only in seller-only types (`SellerProduct`) and the seller product form. Public and buyer types never include it. It must never appear in a URL, share caption, sticker, collage, analytics event or log.
- The delivery PIN exists only in the buyer order view. Never put it in seller or admin types, logs, URLs or share text.

## Browser hardening (Vercel)
- Send a CSP: `default-src 'self'`; `script-src 'self'`; `style-src 'self' 'unsafe-inline'` only if unavoidable; `img-src 'self' data: blob: https://res.cloudinary.com`; `connect-src 'self' <API origin> https://api.cloudinary.com`; `font-src 'self'`; `frame-ancestors 'none'`; `base-uri 'none'`; `form-action 'self'`.
- Also send `Referrer-Policy: strict-origin-when-cross-origin`, `X-Content-Type-Options: nosniff` and `Permissions-Policy` that allows only camera if needed.
- Self-host Plus Jakarta Sans and use inline SVG icons. No Google Fonts or Material Symbols CDN. This also saves data on weak connections.

## Rate limiting (backend)
- In-memory token buckets, one backend instance, reset on restart. Limits are configuration (`kiosq.ratelimit.*`), not code.
- Covered paths: `/api/v1/auth/**` (per IP, 60 per minute, because many merchants share one MTN, Airtel or Glo carrier IP), `/api/v1/orders/*/recover-token` (per IP and per order), `/api/v1/seller/orders/*/deliver` (per IP), `/api/v1/webhooks/flutterwave` (per IP, generous, so real Flutterwave retries are never dropped).
- Login also has per-identifier throttling: 10 failed attempts per 15 minutes per email or phone, whatever the IP. A successful login clears the count. Known trade-off: someone who knows a merchant's email can lock that merchant out of login for up to 15 minutes. The limit is per account, not a security boundary against a determined attacker.
- Over the limit: HTTP 429, code `RATE_LIMITED`, `Retry-After` header. The frontend shows "Too many tries, wait a minute" and never retries in a loop.
- The client IP must come from the platform's forwarded header, taken only from the trusted proxy hop. A client-supplied `X-Forwarded-For` must not let an attacker pick their own bucket.
- Memory is bounded: buckets expire when idle.

## Secrets and logging
- Secrets live in environment variables. `.env` is never committed. Frontend env vars (anything `VITE_*`) are public, so they hold only public values.
- Never log passwords, hashes, JWTs, order tokens, PINs, payment references with customer data, or Flutterwave keys.

## Known gaps in the MVP (do not assume they are covered)
- Rate limiting is per instance and in memory only. It does not cover order creation or product endpoints.
- No password reset, refresh tokens, email verification or JWT revocation.
- Order token recovery by phone is weaker than a one-time code. It is blocked while PAID or DISPATCHED, so a buyer who loses the token in those states can only use the receipt link.
- Phone numbers are compared as written, so `0803...` and `+234803...` are different values.

## Google sign-in (sellers only)
- Server-side authorization code flow. No Google script loads in the browser, so the CSP does not change. The frontend only navigates to `GET /api/v1/auth/google/start`.
- A state cookie (HttpOnly, Secure, SameSite=Lax) must match the `state` returned to the callback. Only Google accounts with a verified email are accepted. A verified email that matches an existing seller signs in to that seller.
- The callback sends the browser to `/auth/google#code=<one-time code>` (fragment, 60 seconds, single use, held in memory). The page strips it and swaps it for the JWT with `POST /api/v1/auth/google/exchange`. The JWT is never put in a URL.
- Google accounts have no password. Their `whatsappPhone` can be empty until they fill in the profile.

## Analytics and SEO
- Google Analytics (`GA_MEASUREMENT_ID` in `src/lib/config.ts`, loaded with gtag.js, no Tag Manager container) is the one approved third-party script. It loads only after the visitor accepts the cookie banner (`src/lib/consent.ts`, `CookieBanner`), only on `/`, `/terms`, `/privacy`, `/p/*` and `/s/*`, with ad personalisation and Google signals off, and it reports only the page path. When a visitor moves to any other page it reloads the page so the script is gone before login, signup, order, seller or admin pages. A "Cookie choices" link lets visitors change their answer. The CSP allows Google's domains for it.
- Vercel Web Analytics is the only analytics. It is cookieless and its script loads from our own origin (`/_vercel/insights`), so the CSP stays `script-src 'self'`. `src/lib/analytics.ts` drops order, admin and auth pages, strips the query string and fragment, and replaces ids under `/app`. Never add `track()` events that carry a PIN, token, price floor or personal data.
- Public pages set their own title, description, canonical and share tags with `useSeo`. Private pages (login, auth callback, 404, order, seller app, admin) are `noindex`, and `robots.txt` disallows `/app`, `/admin`, `/orders/`, `/auth/` and `/login`.
- Link previews from apps that do not run scripts (WhatsApp) read only the fixed tags in `index.html`.

## v1.1 changes

### New caller: the storefront service
| Caller | Credential | Paths |
|---|---|---|
| Storefront server (`kiosq-storefront` on Vercel) | `X-Kiosq-Service-Key` (scoped, server-side only) | `/api/v1/storefront/**` |

- The key is never in a browser bundle, a `NEXT_PUBLIC_*` variable, a URL or a log. Core stores only hashes, accepts two keys during rotation, and uses different keys per environment.
- The service can read public store data and create orders. It cannot read seller private data, other orders, payouts, PINs, tokens or any floor price.
- `X-Kiosq-Client-Ip` (the buyer's IP) is trusted only with a valid key.
- Store origins are not added to CORS, because browsers on store domains never call core.

### Buyer data
- Buyer email is required and is personal data, like phone and address. Never log it, never put it in a URL, never send it to analytics. Only the seller of that order (after payment) and admins can see it.
- The seller may use buyer contact details for that order. Marketing to buyers needs the buyer's separate, unticked opt-in, recorded with a time and source.

### Buyer accounts on stores (spec pending)
- One account belongs to one store. A login on store A gives nothing on store B.
- Passwordless sign-in with an email one-time code, because there is no password reset. Codes are short-lived, single use and rate limited.
- An account never shows the delivery PIN by itself unless the spec decides how.

### Order page and PIN
- The buyer order page, the order token and the PIN stay on the core app origin. They never move to store domains.
- The storefront hands the buyer over with `receiptUrl` (token in the `#t=` fragment). The storefront never logs, stores or forwards it.

### Slugs
- New slugs: 3 to 30 characters, `a-z`, `0-9` and single hyphens, no `--`, not all digits. Existing slugs stay valid.
- The reserved list grows to cover platform words, credential words, banks, payment companies, regulators and big platforms, to stop phishing stores. Core owns the list and exposes it to the storefront.

### Pipeline security
GitHub and deployment security rules are in release-process.md. Treat the pipeline as part of the financial layer.

### Supersedes
- The draft spec's browser-CORS design for storefront origins (D16 in `.kiro/specs/multi-tenant-storefront-api/design.md`).
- Known gap "Rate limiting does not cover order creation": storefront checkout must be rate limited per buyer IP and per store.

### Seller sign-in: passwordless, with refresh cookie (when `passwordless-login` ships)
Spec: `.kiro/specs/passwordless-login/`. Sellers sign in with Google or a 6-digit code emailed by Resend. Admin login is unchanged.
- **Access token:** JWT, 15 minutes (`JWT_SELLER_TTL`), held in JavaScript memory only. Never in `localStorage`, `sessionStorage`, a URL or a log. A page reload gets a new one from the refresh cookie.
- **Refresh token:** 32 random bytes, stored only as a SHA-256 hash in `refresh_tokens`, 60 days sliding, rotated on every use. Cookie `kiosq_rt`: `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth`, no `Domain` (host-only, so it never goes to `{slug}.usekiosq.shop`). The app and API must be on the same site (`usekiosq.shop` and `api.usekiosq.shop`), or browsers drop the cookie.
- **Replay:** a used token that comes back after 30 seconds revokes its whole sign-in chain. Within 30 seconds it is treated as a lost response. `POST /auth/logout` ends one device, `POST /auth/logout-all` ends all of them.
- **CSRF:** `/auth/refresh` and `/auth/logout` return 403 unless `Origin` equals `FRONTEND_ORIGIN`, on top of `SameSite=Strict`. CORS allows credentials for that one exact origin only, never a wildcard.
- **Codes:** `POST /auth/otp/request` answers `202 {}` for any well-formed email, so accounts cannot be discovered. A seller row is created only after the correct code. Codes are stored as HMAC-SHA256 with `OTP_HMAC_KEY` (a different key per environment, at least 32 bytes), valid 10 minutes, single use, 5 wrong tries, one per minute and five per hour per email, 20 requests per hour per IP. Never log a code or the email it was sent to.
- **Step-up:** changing, setting or clearing payout bank details needs `X-Step-Up-Token`, a 5 minute pass from `POST /auth/step-up/verify` after a fresh emailed code. Missing or invalid: `403 STEP_UP_REQUIRED`. The pass has no `role` claim, so it is never accepted as a sign-in. Every bank change writes an audit entry with bank names only, never account numbers. New money-adjacent actions on a seller account should use the same pass.
- **Logged out of other devices:** an access token already issued works until it expires (at most 15 minutes) after a logout. That is why money-changing actions use step-up and not the session alone.
- **Password sign-in and sign-up** stay for one release behind `PASSWORD_LOGIN_ENABLED`, then are removed.
- **Local development against another server:** use the Vite proxy (`DEV_API_PROXY_TARGET`, see `frontend/kiosq/.env.example`), because a cookie from another site is not sent.

### Supersedes (seller sign-in)
- "JWT handling (frontend)": the seller JWT is no longer in `localStorage` key `kiosq.seller.jwt` and no longer lasts 24 hours. The admin JWT rules are unchanged.
- "Logout clears the token. There are no refresh tokens or revocation in the MVP": refresh tokens and revocation now exist for sellers.
- Known gaps "No password reset, refresh tokens, email verification or JWT revocation": covered for sellers (an emailed code replaces the password, and a sign-in proves the email). Access tokens still cannot be revoked before they expire.
- Browser storage: the only seller key kept in `localStorage` is `kiosq.session` (a flag, not a credential, that tells the app to ask the server for a session). The app deletes the old `kiosq.seller.jwt` key on load.
- `X-Step-Up-Token` joins `Authorization` and `X-Order-Token` as a header that must never be logged or put in a URL.
