# Tasks: passwordless seller login

Order matters: each step leaves the app working, so the branch can be deployed to staging after step 6.

- [x] 0. Allow credentials in CORS and add `https://api.usekiosq.shop` to the CSP `connect-src` (old Render origin kept until cutover).
- [x] 1. Migration `V8__passwordless_login.sql` (`refresh_tokens`, `login_codes`) and entities and repositories.
- [x] 2. Config: `kiosq.auth.*` (TTLs, cookie secure flag, password-enabled flag), `OTP_HMAC_KEY` in `application.properties`, `.env.example`, `render.yaml`, test properties. Rate limit rules `kiosq.ratelimit.otp.*`.
- [x] 3. `LoginCodeService` (generate, HMAC, verify, attempt cap, replace-open-code) and the email through the existing Resend client, with a stub for non-prod. Scheduled cleanup with startup catch-up.
- [x] 4. `RefreshTokenService` (issue, rotate with row lock, grace window, family revoke) and `RefreshCookie` helper. Access token TTL to 15 minutes (`JWT_SELLER_TTL`).
- [x] 5. Controllers: `/otp/request`, `/otp/verify`, `/refresh`, `/logout`, `/logout-all`. Origin check. Google exchange sets the cookie. Password login and register issue the cookie too and sit behind the flag.
- [x] 6. Step-up: `/step-up/request`, `/step-up/verify`, gate on `PUT /seller/profile` bank fields, audit entry, `STEP_UP_REQUIRED` error code, CORS allowed header `X-Step-Up-Token`.
- [ ] 7. Backend tests. Written: `PasswordlessLoginIT` (needs Docker), `LoginCodeEmailTest` (jqwik), `OtpKeyAndDeviceLabelTest`; existing tests updated. Not yet run: the `*IT` tests, because Docker was not running on the dev machine. Run `./mvnw verify` with Docker, or let CI do it, then tick this.
- [x] 8. Frontend: `tokenStore` (memory), `request()` refresh and retry with `navigator.locks`, boot refresh, login page, step-up prompt on profile, sign out of all devices, types in `types/api.ts`. `pnpm lint` and `pnpm build` green. Done, plus `client-session.test.ts` (10 tests for the memory token, silent refresh and retry).
- [x] 9. Cookie banner and privacy page wording.
- [x] 10. Steering updates (`security.md`, `tech.md`, `product.md`) and `README` env list.
- [ ] 11. Staging run (run the app on localhost with `DEV_API_PROXY_TARGET`, see `docs/staging.md`; new staging variables: `OTP_HMAC_KEY`, `PASSWORD_LOGIN_ENABLED`, `JWT_SELLER_TTL=PT15M`): Flutterwave test order end to end after a code login, refresh across a browser restart, Safari on iPhone, logout, logout-all, replayed refresh cookie.
- [ ] 12. Production cutover in the order given under "Environments and operations", with a database backup first (migration V8).
