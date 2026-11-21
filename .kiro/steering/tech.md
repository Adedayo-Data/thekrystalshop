---
inclusion: always
---
# Tech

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
