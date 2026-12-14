# kiosq

Escrow trust layer for chat commerce in Nigeria. Backend: `backend/kiosq` (Spring Boot). Frontend: `frontend/kiosq` (React).

## Local environment (backend)

Copy `backend/kiosq/.env.example` to `.env` and fill in values. Never commit `.env`.

New variables for auth and catalog:

| Variable | Required | Purpose |
|---|---|---|
| `CLOUDINARY_CLOUD_NAME` | Yes | Cloud name used to check submitted image URLs. The backend rejects image URLs from any other Cloudinary cloud. |
| `INITIAL_ADMIN_EMAIL` | No | Email of the first admin, created on startup when set. |
| `INITIAL_ADMIN_PASSWORD` | No | Password for that first admin. Set both or neither. |
| `OTP_HMAC_KEY` | Yes | Key that signs emailed login codes: base64 of at least 32 random bytes. Make one with `openssl rand -base64 32`. Use a different key in every environment. |
| `PASSWORD_LOGIN_ENABLED` | No | `true` (default) keeps password login and sign-up for one more release. `false` turns them off. |
| `JWT_SELLER_TTL` | No | Seller access token lifetime. Overrides the default (15 minutes). The refresh cookie keeps sellers signed in for up to 60 days. |
| `JWT_ADMIN_TTL` | No | Admin token lifetime. Overrides the default (8h). |
| `KIOSQ_RATELIMIT_*` | No | Overrides for the rate limit settings, for example `KIOSQ_RATELIMIT_AUTH_CAPACITY`. Defaults live in `application.properties`. |

## After the first deploy

Rate limiting buckets callers by client IP, which on Render comes from the `X-Forwarded-For` header set by Render's proxy. The design could not confirm Render's exact headers, so check this by hand once after the first deploy (see section 11 of `.kiro/specs/02-mvp-auth-catalog/design.md`, "Client IP behind Render"). This is a manual step, not code.

1. From a phone on mobile data, send 11 wrong logins. The 11th must return 429.
2. From a laptop on a different network, log in. It must still work.
3. From the first network, repeat a login with an extra `X-Forwarded-For: 1.2.3.4` request header. The 429 must not go away.

If check 2 fails, the proxy hops are not recognised as internal. Widen `server.tomcat.remoteip.internal-proxies`.

If check 3 fails, the header is trusted from a client-controlled position. Treat the rate limiter as ineffective until this is fixed.
