# Passwordless seller login (email code, Google, long sessions)

Status: draft for founder review. Branch: `feature/passwordless-login`. Not a `[money]` change, but it guards money screens (bank details), so it is held to the same review standard.

## Goal
Sellers sign in with Google or an emailed 6-digit code. No password. A seller who opens the app at least once every 60 days stays signed in. Admin login does not change.

## Decisions (agreed with the founder)
| # | Decision |
|---|---|
| D1 | Access token: JWT, 15 minutes, held in JavaScript memory only. |
| D2 | Refresh token: random opaque value, 60 days sliding, rotated on every use, stored hashed. Lives in an HttpOnly cookie. |
| D3 | The API is served from `api.usekiosq.shop` and the app from `usekiosq.shop`, so the cookie is first-party (same site). |
| D4 | A seller row is created only after the correct code is entered for a new email. |
| D5 | Bank details (and email change) need a fresh code ("step-up") even with a valid session. |
| D6 | Admin login unchanged: password, 8h token in sessionStorage, no refresh. |
| D7 | Existing sellers all have an email, so they move to codes with no data migration. |

## Assumptions to confirm
- A1: Password login and `POST /auth/register` stay for one release behind `kiosq.auth.password-enabled` (default true), then are removed. The login page shows code and Google first.
- A2: Reuse grace window of 30 seconds (see Refresh). Without it, a lost response on a weak connection logs the seller out.
- A3: The cookie `Secure` flag is configurable (`kiosq.auth.cookie-secure`, default true) so local `http://localhost` works.

## Cookie
`kiosq_rt=<token>; HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth; Max-Age=5184000`, no `Domain` attribute (host-only, so it goes only to `api.usekiosq.shop` and never to `{slug}.usekiosq.shop` stores). Staging uses its own API host, so the cookies never mix.

CSRF: `SameSite=Strict` plus an `Origin` header check. `/auth/refresh` and `/auth/logout` return 403 unless `Origin` equals `FRONTEND_ORIGIN`. CORS allows credentials for that one exact origin only.

## Data (Flyway `V8__passwordless_login.sql`, additive only)
`refresh_tokens`: `id`, `seller_id`, `family_id`, `token_hash` (SHA-256, unique), `created_at`, `last_used_at`, `expires_at`, `revoked_at`, `rotated_at`, `device_label` (short, derived from User-Agent, 80 chars max).
`login_codes`: `id`, `email_lower`, `purpose` (`LOGIN` or `STEP_UP`), `code_hmac`, `attempts`, `created_at`, `expires_at`, `consumed_at`. At most one open row per (email, purpose); a new request replaces it.

A 6-digit code has too little entropy for a plain hash, so codes are stored as HMAC-SHA256 with `OTP_HMAC_KEY` (new env var, different per environment). The key is 32 random bytes, Base64 encoded, the same format as `PIN_ENCRYPTION_KEY`. In production the app refuses to start if it is missing or decodes to fewer than 32 bytes. Generate with `openssl rand -base64 32`. Refresh tokens have 256 bits of entropy, so plain SHA-256 is enough.

## Endpoints (`/api/v1/auth`, all public except where noted)
- `POST /otp/request {email}`: always `202 {}`. Sends a code through Resend. Same answer for known and unknown emails, so there is nothing to probe.
- `POST /otp/verify {email, code, ref?}`: on success finds the seller by email, or creates one (same path Google uses: placeholder store name, no phone, auto slug), in one transaction, then issues the session. Returns `{token, expiresAt, seller}` and sets the cookie. Wrong or expired code: `401 UNAUTHORIZED` with one generic message.
- `POST /refresh` (cookie, Origin check): rotates, returns `{token, expiresAt, seller}`, sets the new cookie.
- `POST /logout` (cookie): revokes the token family, clears the cookie. Idempotent.
- `POST /logout-all` (Bearer): revokes every family for the seller.
- `POST /step-up/request` (Bearer, SELLER): sends a `STEP_UP` code to the seller's email.
- `POST /step-up/verify {code}` (Bearer, SELLER): returns `{stepUpToken, expiresAt}`, a 5-minute JWT with `purpose=sensitive` bound to the seller id. The pass is not single use: it works for any number of sensitive changes until it expires. The code behind it is single use.
- Google `POST /google/exchange` also sets the cookie. The seller id still comes only from the server side.

`PUT /seller/profile` requires `X-Step-Up-Token` when the request changes bank code, account number or account name (and email, if email change is ever added). Missing or invalid: `403 STEP_UP_REQUIRED`. Every accepted bank change writes an audit entry with the seller id and the old and new bank name only, never full account numbers in the log.

## Code rules
- 6 digits from `SecureRandom`, valid 10 minutes, single use.
- At most 5 wrong tries per code, then the code is dead.
- Request limits (config under `kiosq.ratelimit.otp.*`, in memory like the rest): 1 send per 60 seconds per email, 5 per hour per email, 20 per hour per IP. Over the limit for the email: still `202`, nothing sent (no signal to an attacker). Over the limit for the IP: `429 RATE_LIMITED`.
- Verify attempts also pass the existing per-IP auth bucket and the login throttle keyed on the email.
- The code and the email are never logged.
- The email is designed, not bare. A new `LoginCodeEmailRenderer` reuses the shell and look of `CampaignEmailRenderer` (paper background, white card with a 2px ink border, Kiosq logo header, Plus Jakarta Sans falling back to Arial). Email clients ignore external CSS and most web fonts, so it is table-based with inline styles. It is sent through `ResendClient.send` with both an HTML and a plain-text body.
  - Subject: `123456 is your Kiosq code`. The code is in the subject so a phone notification shows it and the seller can read it without opening the mail. The same subject style is used by most sign-in emails.
  - Body, top to bottom: logo, a short heading ("Your sign-in code"), one line ("Enter this code in Kiosq to sign in. It works for 10 minutes."), the code in a large bordered box, a green "Only you should use this code" note with a check icon drawn as text, then a small grey line ("Did not ask for this? Ignore this email. Nobody can sign in without the code. Kiosq will never ask you for this code.").
  - Easy to copy: the code is six digits with no spaces or dashes, in one element, 36px, bold, wide letter spacing, with `user-select: all` so one tap or a double click selects all six digits. It sits alone on its own line in the plain-text version too. There are no links or buttons in the email, so there is nothing to phish.
  - Step-up emails use the same template with the heading "Confirm it is you" and a line naming the action in general words ("You asked to change your payout details").
  - Never in the email: the seller's name, store, bank details, IP address or any link.
  - The frontend code input uses `autocomplete="one-time-code"` and `inputmode="numeric"` so phones offer the code from the mail app.

## Refresh
1. Hash the cookie value, load the row `FOR UPDATE`.
2. Missing, expired or revoked: 401, clear the cookie.
3. Already rotated: if rotated less than 30 seconds ago, treat as a lost response and issue a new child token in the same family, leaving the family alive. If older, treat as theft: revoke the whole family, 401.
4. Otherwise mark it rotated, insert the child with `expires_at = now + 60 days`, return a new access token.
A scheduled job (and a run at startup, as for the release job) deletes rows expired more than 7 days ago and consumed or expired codes.

Revocation limit: an access token already issued stays valid up to 15 minutes after logout. That is why money-changing actions use step-up and not the session alone.

## Frontend (`frontend/kiosq`)
- `tokenStore`: the seller access token moves from `localStorage` to a module variable. On load the app removes the old `kiosq.seller.jwt` key, then calls `/auth/refresh`; until it answers the app shows a loading state. This is a one-time cost: sellers signed in with the old token sign in once more.
- `request()` sends `credentials: 'include'` on `/auth/*` calls only. On a seller 401 it tries one refresh (serialised across tabs with `navigator.locks`), retries once, then goes to login.
- Login page: email field, "Send code", 6-digit field with a resend timer, and "Continue with Google". Sign-up and login are the same screen.
- Profile: changing bank details first opens a code prompt, then sends `X-Step-Up-Token`.
- "Sign out of all devices" on the profile page.
- `types/api.ts` gets `SellerAuthResponse.expiresAt`, `StepUpResponse`, and the `STEP_UP_REQUIRED` error code.

## Privacy and cookie wording
The refresh cookie is strictly necessary, so it needs no consent. Wording stays general on purpose:
- Banner: "We use cookies to see how people use Kiosq, so we can make it better. Is that okay?" followed by the "Read more" link. Buttons unchanged.
- Privacy page: one general sentence on essential cookies and similar storage that keep you signed in and keep Kiosq secure, one on optional analytics cookies that need consent. Remove the specific list of tokens, storage types and the Google sign-in cookie. The privacy page still names the analytics provider, because telling people who receives their data is a legal duty, not a technical detail.

## Environments and operations (founder actions)
1. Vercel production: set `VITE_API_BASE_URL=https://api.usekiosq.shop`, redeploy.
2. Render production: `FRONTEND_ORIGIN` stays `https://usekiosq.shop`; add `OTP_HMAC_KEY`; confirm Resend sending domain is verified.
3. Google Cloud console: add `https://api.usekiosq.shop/api/v1/auth/google/callback` as a redirect URI, then change `GOOGLE_REDIRECT_URI` on Render.
4. Flutterwave dashboard: webhook URL can move to `https://api.usekiosq.shop/api/v1/webhooks/flutterwave`. The old Render address keeps working, so do this after login is verified.
5. Staging gets its own API host, `OTP_HMAC_KEY` and frontend origin.
6. After a week with no traffic on the old Render address, remove it from the CSP.

## Steering updates (same branch)
`security.md`: JWT handling (memory access token, cookie refresh, rotation, step-up, 15 min/60 days), the "Known gaps" list (revocation and refresh now exist), the Google flow note on cookies. `tech.md`: new `OTP_HMAC_KEY`, `api.usekiosq.shop`. `product.md`: sign-up is email code or Google, no password.

## Testing
- jqwik: code verification (right code accepted once, any other string rejected, attempt cap), refresh chain (any sequence of rotations leaves exactly one live token per family; replay beyond the grace window revokes the family).
- Integration (`*IT`, Docker): full login with a stub mailer, new seller created only on a correct code, refresh and logout cookies and their flags, Origin check, step-up gate on bank fields, rate limits return 202 silently for the email limit and 429 for the IP limit.
- Frontend: `pnpm lint` and `pnpm build`.

## Out of scope
Buyer accounts on stores (same code engine later, scoped per store), admin passwordless, device management screen beyond "sign out of all devices", phone-number login.
