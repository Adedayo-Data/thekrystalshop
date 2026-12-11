---
inclusion: always
---
# Release process (branches, CI/CD, staging, production)

Kiosq moves real money. The pipeline is part of the financial layer and is held to the same standard. Nothing reaches production without passing staging first.

## Environments
| Environment | Branch | Backend | Frontend | Payments | Data |
|---|---|---|---|---|---|
| Local | any | Docker (Postgres via Testcontainers or docker compose) | `pnpm dev` on localhost | Stub client or Flutterwave test keys | Fake data only |
| Staging | `dev` | Separate Render service and its own database | localhost pointed at the staging API, or a Vercel staging project for beta testers | Flutterwave **test** keys only | Test data. Never copy production buyer data |
| Production | `main` | Render production service | Vercel production | Flutterwave live keys | Real |

Every environment has its own secrets: database, `JWT_SECRET`, `PIN_ENCRYPTION_KEY`, Flutterwave keys and webhook hash, Cloudinary preset, Resend key, Google OAuth client and redirect URIs, storefront service keys. A staging secret never works in production and the reverse. `FRONTEND_ORIGIN` in staging is the staging frontend address (it drives CORS and the Flutterwave return URL).

Staging frontends are not indexable (`noindex`), invite only, and say clearly that payments are test payments.

## Flow
1. Branch from `dev` (`feature/<name>` or `fix/<name>`).
2. Build and test locally: `./mvnw test`, the `*IT` tests with Docker, `pnpm lint` and `pnpm build` in `frontend/kiosq`.
3. Open a pull request into `dev`. CI must pass. Merge.
4. Render deploys staging from `dev` only after the CI checks pass.
5. Test on staging (end to end, Flutterwave test mode, beta testers if needed).
6. Open a pull request from `dev` into `main`. CI must pass and the founder approves.
7. Before a production deploy that includes a migration: back up the production database and confirm it can be restored.
8. Render deploys production from `main` only after the checks pass. Watch the Flyway log and `/actuator/health`, then smoke-test the old flows.

## Branch protection (GitHub settings, `main` and `dev`)
- Pull request required. No direct pushes, no force pushes, no branch deletion.
- Required status checks must pass and the branch must be up to date before merging.
- Solo mode (one developer, today): GitHub does not let you approve your own pull request, so required approvals stay at 0 and "Require review from Code Owners" stays off. The founder's review is reading the `dev` into `main` pull request and its checks before merging it. Do not tick "allow bypass" for admins.
- When a second developer joins: `main` needs one approval, "Require review from Code Owners" goes on (CODEOWNERS lists pipeline, migration and money paths), and stale approvals are dismissed when new commits arrive.
- Conversations resolved before merging.

## Required CI checks
- Backend: `./mvnw verify` (unit tests, jqwik property tests, `*IT` integration tests with Docker on the GitHub runner).
- Frontend: `pnpm install --frozen-lockfile`, `pnpm lint`, `pnpm build`.
- Secret scanning (GitHub secret scanning with push protection, plus a scanner such as gitleaks in CI).
- Dependency review on pull requests, and Dependabot for Maven, pnpm and GitHub Actions.
- Code scanning (CodeQL for Java and TypeScript).

Required status check names (as they appear in GitHub): `backend`, `frontend`, `secret-scan`, `dependency-review`, `codeql (java-kotlin)`, `codeql (javascript-typescript)`. Workflows live in `.github/workflows/`. The Maven wrapper pins the Maven download with `distributionSha256Sum`; gitleaks is downloaded with a pinned SHA-256; known test-only findings are listed by fingerprint in `.gitleaksignore`.

## Pipeline security rules
- Pin third-party actions to a full commit SHA, not a tag.
- Set `permissions:` to the minimum at the top of every workflow (default `contents: read`).
- Never use `pull_request_target` with code from the pull request. Pull requests from forks get no secrets.
- No production secrets in GitHub. Render and Vercel hold them. CI uses only test values.
- Deploy only through Render's "after CI checks pass" trigger (`autoDeployTrigger: checksPass`) or a protected GitHub environment that needs the founder's approval. Never `autoDeployTrigger: commit` for production.
- Two-factor authentication on GitHub, Render, Vercel, Namecheap, Flutterwave, Cloudinary, Resend and the database provider. Few people with access.
- Workflow files and `render.yaml` changes need the founder's review (CODEOWNERS).

## Database migrations
- Flyway files only. Never edit an applied migration.
- Expand and contract: add columns and tables first (nullable or with safe defaults), make code read both, remove old things in a later release.
- Every migration runs on staging before production. Migrations that touch money tables need an integration test.
- Back up before every production migration.

## Money code
- Any pull request that touches fees, totals, stock, the ledger, payments, payouts or refunds says so in its title (`[money]`), includes property and integration tests, and needs the founder's review.

## Rollback
- Feature switches (for example `STOREFRONT_ENABLED`) turn new features off without a deploy.
- Because migrations are additive, the previous image can be redeployed without a down-migration.
- Paid orders always continue through the normal escrow flow.
