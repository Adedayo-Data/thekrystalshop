---
inclusion: always
---
# Tech

> **v1.1 transition.** Kiosq is moving to v1.1 (seller storefronts). The section "v1.1 changes" at the end of this file lists rules that are retired, changed or added. New v1.1 code follows that section. Existing v1.0 behaviour stays as written here until its replacement ships to production. Release rules are in release-process.md.

## Stack
- Backend: Java 21, Spring Boot 3.5.x, jqwik for property-based tests, Maven, Spring Web, Spring Data JPA, Spring Security with JWT, Flyway migrations, PostgreSQL.
- Frontend: React 19, TypeScript, Vite, Tailwind CSS v4, React Router, pnpm. The app lives in frontend/kiosq/. Cloudinary settings come from `VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET` (see frontend/kiosq/.env.example). Never hardcode them. Never use the Tailwind CDN script from the Stitch files.
- Hosting: backend on Render free web service (Dockerfile in /backend/kiosq, which is the Maven project folder and the Render Docker build context; Blueprint at backend/render.yaml), frontend on Vercel, PostgreSQL on an external free-tier provider. Do not use Render's free Postgres (it expires after 30 days).
- Payments: Flutterwave hosted checkout (v3 API). Do not send payment_options; leave Flutterwave's default methods so the buyer chooses how to pay. Buyers are not asked for an email: send a generated per-order alias (order-{shortId}@usekiosq.shop) as the Flutterwave customer email.
- Images: Cloudinary free tier. The browser uploads straight to Cloudinary with an unsigned upload preset (use separate presets for dev and production), then sends the resulting https URL to our API. Cloud name and preset are read from environment variables only: `VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET` in the frontend, `CLOUDINARY_CLOUD_NAME` in the backend (used to check submitted image URLs). The backend never receives image bytes. Resize and re-encode on a canvas before upload. Email: Resend. The seller gets a "paid order" email when a payment is confirmed (`RESEND_API_KEY`, `MAIL_FROM`; sending domain must be verified).
- Tests: JUnit 5 and Spring Boot Test. Prioritise tests for the escrow state machine and money logic. Frontend tests are optional in the MVP, but `pnpm lint` and `pnpm build` (which runs tsc) must pass. The *IT tests need Docker.

## Money rules (strict)
- All amounts are integers in kobo (Java long, SQL BIGINT). Never float or double. Convert to naira only in the UI.
- Prices always come from the database, never from the client.
- Every money movement writes an append-only ledger entry. The ledger must always reconcile with order states.
- Payment confirmation is idempotent, keyed by the Flutterwave transaction reference. Webhooks can arrive twice or late.
- Before an order becomes PAID, verify the payment server-side with Flutterwave's verify endpoint (check status, amount, currency, reference). Also check the webhook signature.
- Payouts and refunds are manual in the beta: an admin marks them paid with a bank transfer reference. The action is idempotent and logged.

## Hosting realities
- The free web service sleeps when idle. Do not rely only on webhooks: also confirm payment when the buyer returns to the order page.
- No cron service. Use Spring @Scheduled, and on startup and every run process anything overdue (catch-up), so a sleeping server never misses a release.
- Keep the JVM small for 512 MB of RAM (set heap limits in the Dockerfile).
- The database (Neon free plan: 100 compute-hours per project per month) sleeps after 5 minutes with no queries and bills compute only while awake. Never add anything that queries it on a timer without a reason: no idle pool connections or keep-alive pings (`minimum-idle=0`, `keepalive-time=0`), uptime pings and the Render health check use `/actuator/health/liveness` (no database), and scheduled jobs skip the database when they know nothing is waiting.

## Security
- Secrets come from environment variables. Never commit .env. Keep a .env.example in the repo.
- Hash passwords with BCrypt. Store delivery PINs encrypted with AES-256-GCM (key from the PIN_ENCRYPTION_KEY environment variable, ciphertext bound to the order), never hashed, so the buyer can see the PIN again. Never expose the PIN to sellers, admins or logs. Allow at most 5 PIN attempts.
- Validate type and size of image uploads.
- Never expose a seller's floor price in any public API response.
- Restrict CORS to the frontend origin.
- Full API and frontend security standards (JWT storage, X-Order-Token, Cloudinary URL rules, CSP) are in security.md. Follow them for any code that touches auth, tokens, uploads or user input.

## API conventions
- Rate limiting: in-memory token buckets (single instance, resets on restart) on auth (60 per minute per IP), recover-token, seller deliver and webhook paths, plus a login throttle of 10 failed attempts per 15 minutes per email or phone. Over the limit returns 429 `RATE_LIMITED` with a `Retry-After` header.
- REST JSON under /api/v1, plural nouns, ISO-8601 UTC timestamps.
- Auth: sellers and admins send `Authorization: Bearer <JWT>`. Buyers send `X-Order-Token`. Public endpoints need neither.
- Seller dashboard numbers (money held, ready for payout, orders awaiting PIN, deals completed) come from `GET /api/v1/seller/dashboard`, computed in SQL. The frontend never sums orders itself.
- TypeScript types for every response live in frontend/kiosq/src/types/api.ts and mirror the backend DTOs (kobo as integer `number`, timestamps as ISO strings, NON_NULL fields optional).
- Errors use one shape: { "code": "...", "message": "..." }.

## v1.1 changes

### Two codebases
- Core: this repo (`theKiosk`): Spring Boot API, seller and admin web app, buyer order page.
- Storefront renderer: the separate repo `kiosq-storefront` (the real one is `~/devzone/projects/kiosq-storefront`; Next.js 16, pnpm, Vercel). The copy inside `theKiosk/kiosq-storefront/` is for reading only and is gitignored.
- **Kiro never edits the storefront code.** When the storefront must change, Kiro lists the change for the storefront team.

### Storefront to core
- Storefront calls core **server to server** only, with a scoped service key in the `X-Kiosq-Service-Key` header. Browsers on store domains never call core directly, so store origins are not added to CORS. This replaces the browser-CORS design in the first draft of `.kiro/specs/multi-tenant-storefront-api/`.
- The storefront passes the buyer's IP in `X-Kiosq-Client-Ip`. Core trusts it only on requests with a valid service key, and uses it for rate limits.
- Keys are stored as hashes, rotatable with two valid keys at once, and different per environment.

### Money rules (added)
- Orders can hold many lines (`order_items`) with a price snapshot per line (product, variant, unit price, quantity). The item subtotal is the sum of the lines, computed in exact `long` arithmetic.
- Stock is reserved atomically when the order is created and returned when the order expires or is cancelled, in the same transaction, with a stock movement record.
- Checkout requires an idempotency key. The same key with the same body returns the same order.
- Delivery fees will be part of the order total. Who receives them, whether the Buyer Protection fee applies to them, refunds and the order cap are decided in the delivery spec. Do not write delivery money code before that spec is approved.
- Every change to money code (fees, totals, stock, ledger, payments, payouts, refunds) needs jqwik property tests, integration tests and the founder's review before it merges.
- Audit everything: every money movement writes a ledger entry; every money decision (verify result, mismatch, flag, admin payout or refund, fee configuration in use) writes an audit entry with the actor and a reason.
- Planned hardening: a daily check that the ledger matches order states, a daily comparison of Flutterwave transactions with the ledger, alerts on payment mismatches and late payments, and a tamper-evident audit chain.
- A scheduled job re-checks unpaid orders that have a payment reference (slow bank transfers), in addition to the webhook and the order-page check.

### Payments (changed)
- Buyers are now asked for an email (required). Flutterwave still receives the per-order alias email (`order-{shortId}@usekiosq.shop`) until the founder decides otherwise. The rule "do not send payment_options" stays.

### Hosting and environments (changed)
- Production is kept awake by a cron ping. A paid instance is planned.
- Render's free plan gives 750 instance hours per workspace per month, and one always-on service uses about 744. A staging service must not share those hours (use a paid instance or a separate workspace or provider).
- Staging: a separate Render service deployed from the `dev` branch, with its own database, Flutterwave **test** keys, Cloudinary preset, `PIN_ENCRYPTION_KEY`, `JWT_SECRET` and service keys. Never copy production buyer data into staging.
- Frontend staging: localhost pointed at the staging API, or a Vercel staging project for beta testers.
- Branches, CI/CD and release rules are in release-process.md.

### Retired v1.0 rules (when the feature ships)
- "Buyers are not asked for an email": retired. Email is required.
- "Hosting realities: the free web service sleeps": production no longer sleeps. Keep the catch-up rules anyway (restarts still happen).

### Seller sign-in (passwordless, when `passwordless-login` ships)
- The API is served at `https://api.usekiosq.shop` (Render custom domain, one CNAME in Namecheap). The app stays at `https://usekiosq.shop`. Same site, so the refresh cookie works. Staging gets its own API host. Rules are in security.md.
- New environment variable `OTP_HMAC_KEY` (base64 of at least 32 random bytes, `openssl rand -base64 32`, different per environment). New `PASSWORD_LOGIN_ENABLED` (default `true`, removed one release later). `JWT_SELLER_TTL` becomes `PT15M` in every environment.
- Sign-in emails go through Resend from `MAIL_FROM`. The Resend sending domain must be verified or codes land in spam, and the free tier is limited to about 100 emails a day.
- `kiosq.auth.cookie-secure` is `true` except in the `local` profile and tests.
- Local frontend against a remote API (for example staging): set `DEV_API_PROXY_TARGET` and `VITE_API_BASE_URL=http://localhost:5173` in `frontend/kiosq/.env`. The Vite dev server forwards `/api`, so the cookie stays first-party. For Google sign-in this way, the server's `GOOGLE_REDIRECT_URI` must be `http://localhost:5173/api/v1/auth/google/callback` (add it in the Google console).
- Flyway `V8__passwordless_login.sql` adds `login_codes` and `refresh_tokens`. A scheduled job (also run at startup) deletes stale rows.

### Retired v1.0 rules (seller sign-in, when it ships)
- "Hash passwords with BCrypt" stays true for existing password accounts and for admins. New sellers have no password.
