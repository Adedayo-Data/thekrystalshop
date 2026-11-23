---
inclusion: always
---
# Security standards (API and frontend)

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
