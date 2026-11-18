---
inclusion: always
---
# Tech

## Stack
- Backend: Java 21, Spring Boot 3.5.x, jqwik for property-based tests, Maven, Spring Web, Spring Data JPA, Spring Security with JWT, Flyway migrations, PostgreSQL.
- Frontend: React 18, Vite, Tailwind CSS v4, JavaScript, React Router, pnpm.
- Hosting: backend on Render free web service (needs a Dockerfile in /backend/kiosq, which is the Maven project folder and the Render Docker build context), frontend on Vercel, PostgreSQL on an external free-tier provider. Do not use Render's free Postgres (it expires after 30 days).
- Payments: Flutterwave hosted checkout (v3 API). Do not send payment_options; leave Flutterwave's default methods so the buyer chooses how to pay. Buyers are not asked for an email: send a generated per-order alias (order-{shortId}@usekiosq.shop) as the Flutterwave customer email.
- Images: free-tier image storage/CDN (for example Cloudinary). Email: a transactional provider with a free tier (for example Resend).
- Tests: JUnit 5 and Spring Boot Test. Prioritise tests for the escrow state machine and money logic. Frontend tests are optional in the MVP.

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

## API conventions
- REST JSON under /api/v1, plural nouns, ISO-8601 UTC timestamps.
- Errors use one shape: { "code": "...", "message": "..." }.
