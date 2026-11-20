# Design Document

## Overview

This design builds the Kiosq web Frontend for the beta MVP loop in `frontend/kiosq/`: seller sign up, products with photos, WhatsApp sharing, buyer checkout through Flutterwave, the buyer order page, seller order handling and the founder admin page. The backend is built. The only backend change is Requirement 23 (`productImageUrl` on `SellerOrderSummary`).

The app is a client-rendered single-page app with React Router, Tailwind CSS v4 and one API client. It has no state library, no UI kit and no form library. Each page loads its own data through one small hook and keeps form state in `useState`.

**Key decisions**

| Decision | Choice | Reason |
|---|---|---|
| Routing | `react-router` v7 in declarative mode (`BrowserRouter`) | Needed by Requirement 1. No loaders or data router, so pages stay plain. |
| Styling | `tailwindcss` v4 with `@tailwindcss/vite`, tokens in `@theme` | Required by the stack. No config file in v4. |
| Server state | One `useAsync` hook | Every page has one or two GETs. A cache library is not worth the weight on weak phones. |
| Forms | Controlled inputs and plain validation functions | At most 4 fields per form, except the product rows, which are a plain array in state. |
| Tests | `vitest` and `fast-check` (dev only) | Requirement 25 needs a runner for four small pure modules. |
| Upload progress | `XMLHttpRequest` inside `lib/cloudinary.ts` | `fetch` has no upload progress. The rule "only the API client calls `fetch`" still holds. The upload sends no Kiosq credentials. |
| Fonts | Four latin `woff2` files committed in `src/assets/fonts/` | Avoids a package that ships every subset into `dist`. |
| CSP API origin | Written into `vercel.json` at deploy time | `vercel.json` cannot read env vars. |

**Research findings that shaped the design**

- The backend reads auth, profile and product bodies as raw JSON and validates each field, so the client sends exactly the field names in the Data Models section.
- `POST /api/v1/orders/{id}/pay` has no body and returns `{ checkoutLink }`.
- `POST /api/v1/orders/{id}/recover-token` takes `{ buyerPhone }` and returns `{ accessToken }`.
- `POST /api/v1/admin/orders/{id}/unlock-pin` returns 204. No admin endpoint lists locked orders, so the admin page uses an order id field (see Admin page).
- `GET /api/v1/seller/orders` returns the latest 100 visible orders. Dashboard figures must not be summed from it.
- Vercel applies every matching `headers` rule, and when two rules set the same header the winner is not guaranteed. The general `Referrer-Policy` rule therefore excludes `/orders/*` with a negative lookahead.

## Architecture

```mermaid
flowchart LR
  subgraph Browser
    Pages --> Hooks[useAsync]
    Pages --> Comps[components]
    Hooks --> Api[api/client.ts]
    Pages --> Lib[lib: money, orderToken, cloudinary, image, share, collage]
    Api --> Store[lib/tokenStore.ts]
    Lib --> Store
  end
  Api -->|fetch, Bearer or X-Order-Token| Kiosq[(Kiosq API on Render)]
  Lib -->|XHR, no Kiosq credentials| Cld[(api.cloudinary.com)]
  Pages -->|img tags| Img[(res.cloudinary.com)]
  Pages -->|window.location| Flw[(Flutterwave checkout)]
  Pages -->|wa.me link| WA[(WhatsApp)]
```

Rules that follow from this picture:

- `fetch` appears only in `src/api/client.ts` (Requirement 1.2). An ESLint `no-restricted-globals` rule for `fetch`, switched off for that one file, enforces it.
- Tokens are read only inside `api/client.ts` and `lib/tokenStore.ts`. Pages never pass a token around.
- Pages never format money themselves. They call `formatNaira`.

### Route table

| Route | Page component | Auth | Endpoints |
|---|---|---|---|
| `/` | `LandingPage` | none | none |
| `/signup` | `SignupPage` | none | `POST /auth/register` |
| `/login` | `LoginPage` | none | `POST /auth/login` |
| `/app` | `SellerDashboardPage` | seller | `GET /seller/dashboard`, `GET /seller/profile`, `GET /seller/products`, `GET /seller/orders` |
| `/app/products` | `ProductsPage` | seller | `GET /seller/products` |
| `/app/products/new` | `AddProductsPage` | seller | `GET /seller/products` (count), `POST /seller/products`, `POST /seller/products/batch` |
| `/app/products/:id` | `EditProductPage` | seller | `GET /seller/products` (find by id), `PUT /seller/products/{id}` |
| `/app/orders` | `SellerOrdersPage` | seller | `GET /seller/orders` |
| `/app/orders/:id` | `SellerOrderPage` | seller | `GET /seller/orders/{id}`, `POST .../dispatch`, `POST .../deliver` |
| `/app/profile` | `ProfilePage` | seller | `GET /seller/profile`, `PUT /seller/profile` |
| `/p/:productId` | `ProductPage` | none, plus seller JWT if present | `GET /products/{id}`, `GET /seller/products` (owner check), `POST /orders`, `GET /orders/{id}`, `POST /orders/{id}/pay` |
| `/p/:productId/offer` | `OfferComingSoonPage` | none | none |
| `/orders/:orderId` | `OrderPage` | order token | `GET /orders/{id}`, `POST .../confirm-delivery`, `GET .../return-rules`, `POST .../disputes`, `POST .../recover-token` |
| `/admin/login` | `AdminLoginPage` | none | `POST /auth/admin/login` |
| `/admin` | `AdminPage` | admin | `GET /admin/payouts`, `POST /admin/payouts/{orderId}/mark-paid`, `GET /admin/disputes`, `POST /admin/disputes/{id}/resolve`, `POST /admin/orders/{id}/unlock-pin` |

There is no single-product seller endpoint, so `EditProductPage` and the owner check load `GET /seller/products` and find the id in the list. With at most 20 products per seller this stays small.

`RequireSeller` and `RequireAdmin` are wrapper route elements. They check that a token exists in storage and redirect to `/login` or `/admin/login` when it does not (Requirements 1.13, 1.14). They never decode the token.

### Folder layout

```
frontend/kiosq/
  .env.example            # adds nothing new; VITE_API_BASE_URL already listed
  index.html              # favicon and apple-touch-icon links
  public/
    favicon.png           # original upload (awning mark)
    favicon-32.png        # 32x32, generated from favicon.png
    apple-touch-icon.png  # 180x180, generated
    icon-192.png          # 192x192, generated
  .vercelignore           # stitch_kiosq_whatsapp_commerce_platform
  vercel.json             # headers and SPA rewrite
  vitest.config.ts        # or a `test` block in vite.config.ts
  src/
    main.tsx              # BrowserRouter, global CSS import
    App.tsx               # route table, auth-failure handler
    index.css             # @import "tailwindcss"; @theme; @font-face
    assets/
      fonts/              # PlusJakartaSans-{400,600,700,800}-latin.woff2
      logo/               # kiosq-logo.png (full lockup, supplied by the founder, D-010)
    api/
      client.ts           # request(), ApiError, auth modes
      auth.ts  seller.ts  products.ts  orders.ts  admin.ts   # thin typed wrappers over request()
    types/api.ts          # extended, see Data Models
    lib/
      config.ts           # env access, BETA_CAP_KOBO, STICKER_LABEL
      money.ts            # formatNaira, parseNairaToKobo
      tokenStore.ts       # seller, admin and order token storage
      orderToken.ts       # buildReceiptLink, readTokenFromLocation
      cloudinary.ts       # isCloudinaryUrl, deliveryUrl, uploadAll
      image.ts            # validateImageFile, resizeToBlob
      share.ts            # buildCaption, renderSticker, shareProduct
      collage.ts          # layoutFor, renderCollage, shareCollage
      errors.ts           # messageFor(ApiError)
      useAsync.ts         # load/error/ready hook
    components/           # see Design system
    pages/                # one file per route, see Screen designs
```

**Logo assets (D-010).** The founder supplied two PNG files. Nothing is taken from the Stitch folders and nothing is redrawn as SVG.
- In-app logo: the full lockup (shop awning with a chat-bubble body, green dot, "Kiosq" wordmark and a "CHAT • COMMERCE" pill) at `src/assets/logo/kiosq-logo.png`. `components/Logo.tsx` renders it as `<img alt="Kiosq">` with explicit `width` and `height` to avoid layout shift, and a `size` prop: `"lg"` is 64px tall and `"md"` is 40px tall. It is never stretched or recoloured and sits on a white or paper surface with clear space around it. If the PNG has no transparent background, it is shown only on white or paper surfaces where its background blends in.
- Minimum sizes: landing, signup, login and admin login use `lg` (at least 64px tall), centred near the top. The seller app header and the buyer product and order pages use `md` (at least 40px tall).
- Favicon: the awning mark without the wordmark, from `public/favicon.png` (the original upload). A task generates `favicon-32.png` (32x32), `apple-touch-icon.png` (180x180) and `icon-192.png` (192x192) in `public/`. `index.html` references them with `<link rel="icon" type="image/png" sizes="32x32" href="/favicon-32.png">` and `<link rel="apple-touch-icon" href="/apple-touch-icon.png">`, and the Vite starter `favicon.svg` and `icons.svg` references are removed.
- Weight: all PNGs get lossless optimisation, and the in-app logo stays under about 40 KB for weak data connections.

### Dependencies to add

| Package | Kind | Why |
|---|---|---|
| `react-router` | dependency | Routing (Requirement 1.1). |
| `tailwindcss`, `@tailwindcss/vite` | devDependency | Styling. The plugin goes in `vite.config.ts`. |
| `vitest` | devDependency | Runs the Requirement 25 tests. |
| `fast-check` | devDependency | Property tests for the round-trip and URL-check properties. |

Nothing else. No analytics, no icon package (inline SVG), no state or form library. Add a `"test": "vitest --run"` script. `pnpm lint` and `pnpm build` must stay clean.

## Components and Interfaces

### API client (`src/api/client.ts`)

```ts
export type AuthMode = 'none' | 'seller' | 'admin' | 'order'

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT'
  body?: unknown            // JSON-serialised when present
  auth?: AuthMode           // default 'none'
  orderId?: string          // required when auth === 'order'
}

export class ApiError extends Error {
  status: number            // 0 for network failure
  code: ErrorCode | 'NETWORK_ERROR'
  constructor(status: number, code: ApiError['code'], message: string)
}

export function request<T>(path: string, opts?: RequestOptions): Promise<T>
export function setAuthFailureHandler(fn: (kind: 'seller' | 'admin') => void): void
```

Behaviour:

1. The URL is `import.meta.env.VITE_API_BASE_URL + '/api/v1' + path`. If the env var is missing the client throws a developer error at first use. All headers are built inside this function.
2. Auth mode picks the credential. `seller` adds `Authorization: Bearer <seller jwt>`. `admin` adds the admin JWT the same way. `order` adds `X-Order-Token: <token for orderId>`. `none` adds nothing. A token is never put in a URL or sent to another origin because the base URL is fixed.
3. A 2xx response is parsed as JSON. 204 returns `undefined`.
4. A non-2xx response is parsed as `{ code, message }`. If the body is not that shape, the client uses the status to pick `code` (`UNAUTHORIZED`, `FORBIDDEN`, `RATE_LIMITED`, else `INTERNAL_ERROR`) and a generic message.
5. A thrown `fetch` (offline, CORS, DNS) becomes `ApiError(0, 'NETWORK_ERROR', ...)`.
6. On 401 with `auth` of `seller` or `admin`, the client clears that token and calls the registered handler, which navigates to `/login` or `/admin/login` (Requirements 1.7, 1.8). On 401 with `auth: 'order'`, it does nothing extra. The order page shows "Get back into your order".
7. On 403 and 429 it throws like any other error. Callers show the message from `errors.ts` and never retry. There is no retry logic anywhere in the client. The user retry action calls `reload()` on the hook.
8. The client never logs request headers, bodies or tokens.

The typed wrappers (`api/seller.ts` and the others) are one-liners such as `export const getDashboard = () => request<DashboardSummary>('/seller/dashboard', { auth: 'seller' })`.

### Load-state hook (`src/lib/useAsync.ts`)

```ts
export type AsyncState<T> =
  | { status: 'loading' }
  | { status: 'error'; error: ApiError }
  | { status: 'ready'; data: T }

export function useAsync<T>(load: () => Promise<T>, deps: unknown[]):
  { state: AsyncState<T>; reload: () => void }
```

It ignores results that arrive after unmount or after a newer call. Pages map `loading`, `error` and `ready` to `LoadingState`, `ErrorState` and the content, and show `EmptyState` when `ready` holds an empty list (Requirements 3.7 to 3.9). 5xx and network errors render `ErrorState` with a retry button wired to `reload` (Requirement 1.12).

### Token storage (`src/lib/tokenStore.ts`)

```ts
export const SELLER_KEY = 'kiosq.seller.jwt'        // localStorage
export const ADMIN_KEY = 'kiosq.admin.jwt'          // sessionStorage
export const orderKey = (orderId: string) => `kiosq.order.${orderId}`  // localStorage

export function createTokenStore(local: Storage, session: Storage): {
  getSeller(): string | null;  setSeller(t: string): void;  clearSeller(): void
  getAdmin(): string | null;   setAdmin(t: string): void;   clearAdmin(): void
  getOrder(id: string): string | null; setOrder(id: string, t: string): void; clearOrder(id: string): void
}
export const tokenStore = createTokenStore(localStorage, sessionStorage)
```

The factory takes `Storage` objects so the unit tests use an in-memory fake and need no `jsdom`. A decoder `tokenExpiresSoon(jwt)` reads only the `exp` claim to show an "expires soon" notice (Requirement 5.7). Nothing else uses decoded claims.

### Receipt link and order-page start-up (`src/lib/orderToken.ts`)

```ts
export function buildReceiptLink(origin: string, orderId: string, token: string): string
// `${origin}/orders/${orderId}#t=${encodeURIComponent(token)}`  (never a query string)

export function readTokenFromLocation(hash: string, search: string): string | null
// fragment `#t=` first, then query `?t=`; decodes with URLSearchParams
```

Order of operations when `OrderPage` mounts (Requirement 14.1):

```mermaid
sequenceDiagram
  participant P as OrderPage
  participant L as orderToken + tokenStore
  participant A as api client
  P->>L: readTokenFromLocation(location.hash, location.search)
  alt token found
    P->>L: tokenStore.setOrder(orderId, token)
    P->>P: history.replaceState(null, '', '/orders/' + orderId)
  end
  P->>P: set ready = true
  P->>A: GET /orders/{id} with X-Order-Token (only after ready)
```

`ready` is component state. The fetch hook is not called until `ready` is true, so no request is sent while the token is still in the address bar. The extraction effect is idempotent, so React StrictMode running it twice is harmless: the second run finds no token in the URL and the stored one is already saved. Because `replaceState` removes the query and fragment, nothing is left in history or in the Referer. `<meta name="robots" content="noindex">` is added by a small `useNoIndex()` effect, and the `Referrer-Policy: no-referrer` header comes from `vercel.json`.

When the order reaches `PAID_OUT`, `REFUNDED`, `EXPIRED` or `CANCELLED` and the page shows no open action, the page calls `tokenStore.clearOrder(orderId)` (Requirement 14.5). Open actions exist only in `DELIVERED` and `DISPUTED`, so a final state never has one.

### Money helpers (`src/lib/money.ts`)

```ts
export const BETA_CAP_KOBO = 5_000_000            // from lib/config.ts, N50,000
export function formatNaira(kobo: number): string
export type ParseResult = { ok: true; kobo: number } | { ok: false; error: string }
export function parseNairaToKobo(text: string, capKobo?: number): ParseResult
```

`formatNaira` rules:

- Input must be a safe integer. Otherwise it throws, because a non-integer amount is a programming error and must not render.
- It works on the decimal string of the absolute value. The string is left-padded to at least 3 digits. The last two digits are kobo, the rest is naira. Thousands separators are added to the naira part with a regex over the string. No arithmetic on floats occurs.
- Kobo digits show only when the kobo part is not `00`. Output looks like `₦28,000` or `₦28,000.50`. A negative input gets a leading `-` (not expected in the UI).

`parseNairaToKobo` rules:

1. Remove commas, whitespace and one leading `₦`.
2. Empty, a leading `-`, or any character other than digits and one `.` gives an error ("Enter an amount in naira").
3. More than 2 digits after the dot gives an error ("Use at most 2 decimal places").
4. Strip leading zeros from the whole part. If the result is longer than 9 digits, return the cap error without converting to a number. Otherwise the kobo string is whole + fraction right-padded to 2 digits, converted once with `Number`.
5. A value above `capKobo` returns an error that names the cap through `formatNaira(capKobo)` ("Price can be at most ₦50,000 during the beta").
6. `0` parses to 0. Whether a price must be above zero is the server's rule; the product form only blocks an empty field and shows the server message for anything else.

### Image helpers (`src/lib/image.ts`)

```ts
export const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/webp']
export const MAX_BYTES = 5 * 1024 * 1024
export function validateImageFile(file: File): string | null     // error message or null
export function resizeToBlob(file: File, maxSide = 1600, quality = 0.8): Promise<Blob>
```

`resizeToBlob` decodes with `createImageBitmap` (falls back to an `Image` element), scales so the longest side is at most 1600px, draws on a canvas and calls `canvas.toBlob('image/webp' or 'image/jpeg', 0.8)`. It chooses WebP when `toBlob` honours it and JPEG otherwise. Re-encoding drops EXIF data including GPS (Requirement 7.2).

### Cloudinary helpers (`src/lib/cloudinary.ts`)

```ts
export function isCloudinaryUrl(url: string, cloudName: string): boolean
export function deliveryUrl(url: string, width: number): string        // inserts f_auto,q_auto,w_<width>/
export function uploadsConfigured(): boolean                           // both env vars present
export interface UploadJob { id: string; blob: Blob }
export type UploadEvent =
  | { id: string; kind: 'progress'; percent: number }
  | { id: string; kind: 'done'; url: string }
  | { id: string; kind: 'failed'; reason: string }
export function uploadAll(jobs: UploadJob[], onEvent: (e: UploadEvent) => void): Promise<void>
```

- `isCloudinaryUrl` parses with `new URL`. It returns true only when the protocol is `https:`, the host is exactly `res.cloudinary.com`, there is no username, password or explicit port, and the normalised path starts with `/<cloudName>/image/upload/`. It is false for an empty cloud name. The trailing slash in the prefix stops `demo` from matching `demo2`.
- `deliveryUrl` inserts `f_auto,q_auto,w_<width>/` right after `/image/upload/`. It returns a placeholder path when `isCloudinaryUrl` fails, so a bad URL is never rendered.
- `uploadAll` runs a pool of at most 3 `XMLHttpRequest` uploads to `https://api.cloudinary.com/v1_1/<cloud>/image/upload` with a `FormData` of `file` and `upload_preset`. It reports progress from `xhr.upload.onprogress`. When Cloudinary answers it reads `secure_url` and accepts it only if `isCloudinaryUrl` passes (Requirement 7.7). A failed job reports `failed` and does not stop the others. The caller retries by calling `uploadAll` again with only the failed jobs (Requirement 7.6). The XHR sets no `Authorization` header and `withCredentials` stays false (Requirement 7.8).
- If either env var is missing, `uploadsConfigured()` is false. Upload buttons are disabled and `DevConfigError` is shown (Requirement 7.4).

### Share helpers (`src/lib/share.ts`, `src/lib/collage.ts`)

`lib/config.ts` holds `export const STICKER_LABEL = 'Pay Safe with Kiosq'`, the only place the text is written (Requirement 11.2).

```ts
export function productLink(origin: string, productId: string): string       // `${origin}/p/${id}`
export function buildCaption(p: { name: string; askingPriceKobo: number }, link: string): string
export function renderSticker(imageUrl: string): Promise<Blob>
export type ShareOutcome = 'shared' | 'fallback-opened' | 'caption-only' | 'cancelled'
export function shareProduct(p: SellerProduct): Promise<ShareOutcome>

// collage.ts
export type Rect = { x: number; y: number; w: number; h: number }
export function layoutFor(count: 2 | 3 | 4, size: number): Rect[]
export function pickFour<T>(items: T[]): T[]                                  // random 4, no repeats
export function renderCollage(urls: string[]): Promise<Blob>                  // under 1 MB
export function shareCollage(products: SellerProduct[]): Promise<ShareOutcome>
```

- `renderSticker` loads the product image with `crossOrigin = 'anonymous'` from `deliveryUrl(url, 1200)`, draws it on a canvas, then draws a black pill with white `STICKER_LABEL` text in the bottom-right corner, sized relative to the image width so it stays readable in the WhatsApp preview. It exports JPEG at 0.85.
- `buildCaption` uses a template with the product name, `formatNaira(askingPriceKobo)` and the link. It takes only those inputs, so the floor price cannot reach a caption. `shareProduct` takes the `SellerProduct` type but copies only name, id, image and asking price into the caption and sticker.
- Sharing: if `navigator.canShare?.({ files: [file] })` is true, call `navigator.share({ files, text })`. If not, create a `blob:` object URL and trigger a download through a temporary anchor, then `window.open('https://wa.me/?text=' + encodeURIComponent(caption + '\n' + link))`. If `renderSticker` throws (tainted canvas, load error), share the caption and link only and return `'caption-only'` so the sheet can tell the seller (Requirement 11.7). A user cancelling the share dialog is `'cancelled'`, not an error.
- Collage layouts for a square canvas of `size` pixels, with a 4px gap drawn as paper colour:
  - 2 products: two vertical panels, each `size/2 - gap/2` wide and full height.
  - 3 products: one large tile filling the left half (full height), two small tiles stacked in the right half.
  - 4 products: 2x2 grid.
  - Each photo is drawn with a centre crop into its rect (`drawImage` with source crop) and is used once. The function never fills a slot with a repeated photo.
  - 1 product: `shareCollage` calls `shareProduct`. More than 4: the Share sheet shows "Pick 4" with a trim list and a "Pick 4 for me" button that calls `pickFour`.
- `renderCollage` exports at `size` 1080, starting at WebP/JPEG quality 0.85. While the blob is over 1 MB it lowers quality in 0.1 steps to 0.5, then reduces `size` to 900 and 720. The collage is the first and only image file, with the general caption (store link text plus each product name and price) as `text`. The sticker label is drawn once in the bottom-right corner of the collage.

## Design system implementation

### Tailwind v4 tokens (`src/index.css`)

```css
@import "tailwindcss";

@font-face { font-family: "Plus Jakarta Sans"; font-weight: 400; font-display: swap;
  src: url("./assets/fonts/PlusJakartaSans-400-latin.woff2") format("woff2"); }
/* same block for 600, 700 and 800 */

@theme {
  --font-sans: "Plus Jakarta Sans", system-ui, sans-serif;
  --color-paper: #FAFAFA;        /* page background */
  --color-card: #FFFFFF;
  --color-ink: #0A0A0A;          /* text, borders, primary buttons */
  --color-ink-soft: #444748;
  --color-rule: #E5E5E5;         /* 1px list dividers, dot grid */
  --color-hint: #737373;         /* placeholder text */
  --color-kiosq-green: #25D366;  /* buttons and highlights only, black text on it */
  --color-trust: #15803D;        /* green text and borders on light surfaces */
  --color-trust-wash: #DCFCE7;
  --color-danger: #BA1A1A;
  --color-danger-wash: #FFDAD6;
  --color-warn: #B45309;
  --color-warn-wash: #FEF3C7;
  --radius-card: 16px;
  --radius-input: 12px;
}
```

- Fonts: weights 400 (body), 600 (labels), 700 (headlines, buttons) and 800 (display and currency). Files are the Latin-subset `woff2` from Fontsource, downloaded once (`@fontsource/plus-jakarta-sans` files, not installed as a dependency) into `src/assets/fonts/`. Vite hashes and emits only these four files. `index.html` preloads the 400 and 700 files.
- Dot-grid canvas: a `.dot-grid` utility using `radial-gradient` would break the "no gradients" rule in spirit, so the dots are an inline SVG data pattern in a `background-image: url("data:image/svg+xml,...")`. `img-src` already allows `data:`.
- No box shadows. The optional hard offset is the utility `.hard-offset` (`box-shadow: 3px 3px 0 0 #0A0A0A`, zero blur), used only on primary actions.
- Min touch target 44px everywhere; pill buttons `min-h-12` (48px).
- The green rule: green is used on WhatsApp share buttons, success toasts, escrow and verified badges, active filters and finished milestones, always with an icon and words. Error and warning use `danger` and `warn`. Primary buttons stay ink.

### Shared components (`src/components/`, one per file)

| Component | Purpose and notes |
|---|---|
| `Icon` | One file that exports a typed `<Icon name="lock" />`. A `Record<IconName, ReactNode>` maps names to inline SVG paths (lock, shield, check, warning, share, copy, camera, whatsapp, chevron, plus, close, image). No icon package. Every icon is `aria-hidden` unless it has a label. |
| `Button` | Variants `primary` (ink), `secondary` (white, ink border), `whatsapp` (green with black text and the WhatsApp icon), `danger`. Props include `loading` and `disabled`. While `loading`, it is disabled so one tap sends one request (Requirement 20.4). |
| `Card` | White, 2px ink border, `rounded-card`. |
| `Field` | Label, input or textarea, hint and error text in one block, 48px input height, 2px ink border. |
| `StatusBadge` | Maps `OrderState` to words, colour and icon: PAID "Paid, held in escrow" (green, lock), DISPATCHED "On the way" (neutral), DELIVERED "Delivered, checking time" (neutral), RELEASABLE "Waiting for payout" (green, check), PAID_OUT "Paid out" (green, check), DISPUTED "Issue reported" (amber), REFUNDED "Refunded" (neutral), CREATED "Not paid yet" (amber), EXPIRED and CANCELLED "Not paid" (neutral). |
| `MoneyLines` | Takes `itemPriceKobo`, `buyerFeeKobo`, `totalKobo`. It always renders three rows: Item, "Kiosq fee" and Total, using `formatNaira`. When the fee is 0 the middle row reads "Kiosq fee: ₦0" (D-007, Requirements 13.2 and 15.7). It has no prop for the seller fee. |
| `ComingSoon` | Wrapper that renders its children with `aria-disabled="true"`, `inert`, `tabIndex={-1}` on interactive descendants through the `inert` attribute, `pointer-events-none`, reduced opacity and a "Coming Soon" pill. Inputs inside are also `disabled` by the caller. A click handler on the wrapper calls `preventDefault` and does nothing else. A prop `sample` adds a "Sample" label for figures (Requirement 22). |
| `LoadingState`, `EmptyState`, `ErrorState` | `LoadingState` takes an optional message ("Checking your payment"). `EmptyState` takes a title, text and an optional action link. `ErrorState` takes the `ApiError`, shows `messageFor(error)` and a "Try again" button. |
| `Sheet` | Bottom sheet (`role="dialog"`, `aria-modal`, 2px ink top border, focus moved in on open, Escape and a close button). Used for checkout, Share, report an issue and admin confirmations. |
| `ConfirmDialog` | Built on `Sheet`: title, text, confirm and cancel buttons. Used for admin money actions. |
| `Toast` | A small success or error message pinned above the bottom edge. Success uses green with a check icon and words. |
| `Logo` | `<img src={kiosqLogo} alt="Kiosq">` with explicit width and height and a `size` prop (`"lg"` 64px, `"md"` 40px). See Logo assets. |
| `AppHeader`, `SellerTabs` | Seller shell: header with the `md` logo and store name, bottom tab bar (Home, Products, Orders, Profile) with 48px targets and a green active highlight. |
| `ProductImage` | `<img>` that builds its `src` and `srcSet` with `deliveryUrl`, sets `loading="lazy"` (except the first image on a page), `width`, `height` and a fixed aspect box to avoid layout shift. |
| `PhotoPicker`, `ProductRow`, `ShareSheet`, `CheckoutSheet`, `ReceiptLinkCard`, `PinCard`, `Milestones`, `ReportIssueSheet`, `RecoverAccess`, `DevConfigError` | Feature pieces used by the pages below. |

All text from the API or users is rendered as React text children. The code base has no `dangerouslySetInnerHTML` or `eval`; an ESLint rule (`react/no-danger` equivalent through `no-restricted-syntax` on the `dangerouslySetInnerHTML` JSX attribute and `no-eval`) enforces it (Requirement 3.10).

## Screen designs

Every page shows `LoadingState` while loading, `ErrorState` on failure and `EmptyState` for empty lists. Copy follows product.md. "Delivery person" is the only wording used. No page names an AI persona.

### Landing (`/`)

The `lg` logo is centred near the top. Static. Headline and purpose, three plain steps (pay into escrow, seller sends, you confirm and money is released), the allowed trust lines ("Your money is held in escrow until you confirm delivery", "Pay safe with Kiosq"), and buttons to `/signup` and `/login`. No numbers, testimonials or seller counts. A "Haggle with a price chat" teaser and a "Share your whole catalog" teaser are wrapped in `ComingSoon`.

### Signup and login (`/signup`, `/login`)
- Both screens show the `lg` logo (at least 64px tall), centred near the top.

- Signup fields: full name, store name, email, WhatsApp phone, password (at least 8 characters). The body is `{ fullName, storeName, email, whatsappPhone, password }`. No bank details. On 201 it stores `token` through `tokenStore.setSeller` and navigates to `/app`. 400 `VALIDATION_ERROR` and 409 `CONFLICT` messages show next to the form.
- Login fields: `identifier` (email or phone) and password, sent as `{ identifier, password }`. A 401 shows "Wrong details, try again". A 429 shows "Too many tries, wait a minute".
- The seller layout calls `tokenExpiresSoon` and shows a "Your sign-in ends soon" notice. Logout clears the token and goes to `/login`.

### Dashboard (`/app`)

- Loads `getDashboard`, `getProfile`, `listProducts` and `listOrders` in parallel. The profile gives the store name for the greeting. A failure in the dashboard call shows the page `ErrorState`. Failures in the product or order lists show an error only inside their own card.
- Four number cards come straight from `DashboardSummary`: "In escrow" (`lockedInEscrowKobo`), "Waiting for payout" (`availablePayoutKobo`), "Orders waiting for a PIN" (`awaitingPinCount`) and "Deals completed" (`dealsCompletedCount`). The page never sums orders (Requirement 6.2).
- The latest 4 products and 4 orders link to `/app/products` and `/app/orders`.
- Bank reminder (Requirement 19.4): shown when `availablePayoutKobo > 0` and the profile has no bank details. It links to `/app/profile`. This uses the server-computed number, not the order list, because the list holds only the latest 100.
- Views, offers, growth chart, AI assistant card and "Share entire catalog" are `ComingSoon` blocks; any figure inside is labelled "Sample".

### Add products (`/app/products/new`)

State: `rows: Row[]` where `Row = { key, file, previewUrl, blob?, imageUrl?, upload: 'idle' | 'uploading' | 'done' | 'failed', percent, name, askingText, floorText, description, error? }`.

1. The page loads `listProducts` for the count and shows "N of 20 used". At 20 it disables the picker and explains the limit. If the seller picks more photos than slots remain, extra photos are dropped and the page says how many slots remain.
2. Each picked file goes through `validateImageFile`, then `resizeToBlob`. A row appears with a preview from `URL.createObjectURL` (revoked on removal).
3. A note above the price field says "Prices can be at most ₦50,000 during the beta" using `formatNaira(BETA_CAP_KOBO)`. The floor price field says "Buyers never see this price. Leave it empty to use your asking price."
4. On "Save as Draft" or "Save and Share" the page uploads rows that are not `done` with `uploadAll` (3 at a time, progress per row). Failed rows show "Try again" and only those are re-sent.
5. When every row has a URL and valid text, it converts prices with `parseNairaToKobo` and sends one `POST /seller/products` for one row, or `POST /seller/products/batch` with `{ products: [...] }` for two or more. Each item is `{ name, description, imageUrl, askingPriceKobo, floorPriceKobo?, active }`. `floorPriceKobo` is left out when the field is empty. Draft sends `active: false` and a published save sends `active: true`.
6. A `VALIDATION_ERROR` whose message starts with `products[<i>].` is shown on row `i`. Uploaded URLs stay in state so the seller fixes and resends without re-uploading. The batch is atomic on the server, so nothing was created.
7. "Save and Share" opens `ShareSheet` with the saved products returned by the API. A draft is not shareable, so "Save as Draft" never opens it.
8. "Fill title from photo" and "Write caption with AI" are `ComingSoon`.

### Products (`/app/products`)

Loads `listProducts`. Name search filters in the browser, case-insensitive. Filter pills All, Active, Hidden. Selecting products shows a count and "Select all". "Share selected" opens `ShareSheet` in bulk mode (P2); until Requirement 21 is built it is a `ComingSoon` button. Empty state links to `/app/products/new`.

### Edit product (`/app/products/:id`)

Loads `listProducts` and finds the id. A missing id shows a not-found state. The form edits name, description, asking price, floor price and an Active switch ("Visible to buyers"). Save sends `PUT /seller/products/{id}` with the same body shape as create, keeping the existing `imageUrl` (changing the photo is out of scope for the MVP). The floor price field exists only on this page and the add page, and the type is `SellerProduct`.

### Share sheet (`ShareSheet`)

Opens from add, products, dashboard and the owner view. Single mode shows the sticker preview (from `renderSticker`), an editable caption textarea and a green "Share to WhatsApp" button. Bulk mode (P2) shows the collage preview and the trim controls. It shows the outcome: shared, "Image saved, WhatsApp opened", or "We could not add the picture, so we shared the text and link". "Write caption with AI" is `ComingSoon`.

### Product page (`/p/:productId`)

- Loads `GET /products/{id}`. A 404 shows a not-found state. It shows the image, name, description, `formatNaira(priceKobo)`, store name (when present) and a plain "How escrow works" card. It shows no seller email, phone, bank or id and no rating, orders fulfilled, stock, material table or location (Requirement 12.9).
- Owner view (Requirement 12.2): when a seller token exists, the page also calls `listProducts`. If the list contains the product id, it shows Edit and Share instead of Buy. If the call fails or there is no token, it shows the buyer view. The decision never reads the decoded token.
- "Make an offer" is a `ComingSoon` button. `/p/:productId/offer` shows a disabled "Price chat" screen with a disabled input and send button, and any figures labelled "Sample".
- "Buy" opens `CheckoutSheet`.

The buyer product page shows the `md` logo (at least 40px tall) in its header.
### Checkout sheet
The sheet has two steps, details and review (D-009). The frontend holds no fee constant and assumes no fee before the order exists.
1. Details step fields: name, Nigerian phone, delivery address. No email. It shows the item price only, from `PublicProductView.priceKobo` through `formatNaira`, with the note "You'll see the Kiosq fee and total before you pay". `PublicProductView` is not changed and carries no fee.
2. Submit calls `POST /orders` with `{ productId, buyerName, buyerPhone, deliveryAddress }`. On success it calls `tokenStore.setOrder(orderId, accessToken)` first, before any other request (Requirement 13.5). It then calls `GET /orders/{id}` with the `X-Order-Token`.
3. Review step: `MoneyLines` rendered from the `OrderView` fields `itemPriceKobo`, `buyerFeeKobo` and `totalKobo` (always three rows, "Kiosq fee: ₦0" when the fee is 0), together with `ReceiptLinkCard` ("Save your receipt link", Copy, Share to myself, warning to share it only with yourself) and a primary "Continue to payment" button. The link is built with `buildReceiptLink`. The fee and total are therefore shown before payment (Requirement 13.2), and the buyer must tap Continue, so the card is seen before the browser leaves.
4. If the `GET /orders/{id}` call fails, the sheet shows an `ErrorState` with a retry that repeats only the GET and keeps the order. It never shows a made-up fee, and "Continue to payment" stays hidden until the GET succeeds.
5. Continue calls `POST /orders/{id}/pay` and sets `window.location.assign(checkoutLink)`. On `PAYMENT_INITIATION_UNAVAILABLE` it shows a retry button that repeats only the pay call and keeps the order.
6. `ORDER_LIMIT_EXCEEDED` shows the cap message with `formatNaira(BETA_CAP_KOBO)`. No payment provider key is in the browser.

### Order page (`/orders/:orderId`)
- The page header shows the `md` logo (at least 40px tall).

- Start-up follows the sequence in Components and Interfaces. If there is no stored token after extraction, the page goes straight to `RecoverAccess`.
- While loading it shows "Checking your payment". The `GET /orders/{id}` call also makes the server confirm payment, so a buyer returning from Flutterwave sees the new state. If the state is still `CREATED` after return, the page says "We have not confirmed your payment yet" with a "Check again" button (one manual reload, no automatic loop). A 503 shows `ErrorState` with retry (Requirement 15.2).
- Content by state:
  - Header: product image and name, `StatusBadge`, `Milestones` (Paid, Dispatched, Delivered, Released).
  - `PinCard` renders only when `state` is `PAID` or `DISPATCHED` and `deliveryPin` is present: "Give this PIN to the delivery person only when you have your item." It never renders in any other state and the PIN is not logged or put in the URL.
  - `MoneyLines` with the always-on "Kiosq fee" line. No seller fee, bank account, waybill, tracking number or delivery fee exists on the page.
  - `DELIVERED`: inspection deadline, "Confirm delivery and release funds" (`POST .../confirm-delivery`) and "Report an issue" while now is before `inspectionDeadline`.
  - `RELEASABLE`: "Waiting for payout" for the seller side and "Released after you confirm or after 24 hours with no issue".
  - `DISPUTED`, `PAID_OUT`, `REFUNDED`, `EXPIRED`, `CANCELLED`: a plain sentence for the final or paused state.
- `ReceiptLinkCard` also appears on the order page in `PAID` and `DISPATCHED`, with stronger wording, because the receipt link is the only way back in during those states.
- `ReportIssueSheet`: first loads `GET .../return-rules` and shows the rules (buyer pays return transport; the item must come back unbroken and in original condition). Then the reason choices map to the API values `NOT_DELIVERED_OR_DELAYED`, `NOT_AS_DESCRIBED`, `DAMAGED`, `OTHER` and an optional note. Photos go through the image pipeline and are required for every reason except `NOT_DELIVERED_OR_DELAYED`. The request body is `{ reason, note, photoUrls }`. `INSPECTION_WINDOW_CLOSED` and `PHOTOS_REQUIRED` get their own messages.
- `RecoverAccess` ("Get back into your order") shows when the token is missing or a call returns 401. The phone field sends `{ buyerPhone }` to `recover-token`. The response `accessToken` is stored and the order reloads. Any 403 shows "We could not match that phone number". During `PAID` or `DISPATCHED` (when the page knows the state from an earlier load) it explains that phone recovery is not available and the receipt link is the way back in. If the token was rejected it adds "Your old link may have been replaced. You can get back in again here."

### Seller orders (`/app/orders`)

Loads `listOrders`. Rows show `ProductImage` thumbnail (placeholder when `productImageUrl` is missing), product name, `StatusBadge`, `formatNaira(totalKobo)` and date. Filters are All, Waiting for PIN (`DISPATCHED`), Paid (`PAID`), Delivered, Waiting for payout (`RELEASABLE`), Paid out and Issues (`DISPUTED`, `REFUNDED`); they filter the loaded list in the browser. There are no totals or rates cards (D-003).

### Seller order detail (`/app/orders/:id`)

- Loads `GET /seller/orders/{id}`. Shows buyer name, phone, delivery address, state, `formatNaira(totalKobo)` and "You receive" with `formatNaira(payoutKobo)`. It never shows a PIN, token or payment reference.
- `PAID`: dispatch form with three choices ("I am delivering" = `SELLER`, "Someone I trust" = `TRUSTED_PERSON`, "Courier" = `COURIER`) and an optional packed-item photo through the image pipeline. Sends `{ deliveryMethod, packedPhotoUrl? }`.
- `DISPATCHED`: a 4-digit numeric PIN input (`inputMode="numeric"`, `maxLength=4`) with the text "Ask the buyer or delivery person for the PIN." Sends `{ pin }`. `PIN_INCORRECT` (422) shows "That PIN is not right" and clears the input. `ORDER_LOCKED` (423) or `pinLocked: true` disables the input and shows "This order is locked after 5 wrong tries. Contact Kiosq support to unlock it." 429 shows the wait message. On success the inspection deadline from the response is shown.
- `RELEASABLE` shows "Waiting for payout". There is no delivery person page or link (D-006).

### Profile (`/app/profile`)

Loads `GET /seller/profile`. Fields: full name, store name, WhatsApp phone and optional bank name, account number, account name. Save sends `PUT /seller/profile` with `{ fullName, storeName, whatsappPhone, bankName?, accountNumber?, accountName? }`. The three bank fields are all sent or all left out, because the server requires them together. Validation messages show next to the form. A reminder appears when `availablePayoutKobo > 0` and no bank details exist.

### Admin (`/admin/login`, `/admin`)

- The login screen shows the `lg` logo (at least 64px tall), centred near the top. Login sends `{ email, password }` to `POST /auth/admin/login` and stores `token` with `setAdmin` (sessionStorage).
- The page loads `GET /admin/payouts` and `GET /admin/disputes`. A payout row shows order id (short), `formatNaira(payoutKobo)`, `formatNaira(sellerFeeKobo)` and bank details (or "No bank details yet"). "Mark paid" opens `ConfirmDialog` with a transfer reference field and sends `{ transferReference }` only. The button is disabled while the request runs. `TRANSFER_REFERENCE_CONFLICT` shows "That reference is already used."
- A dispute row shows reason, note, photo thumbnails (through `deliveryUrl`) and status. "Refund buyer" requires a refund transfer reference, "Release to seller" sends no reference. Both confirm first. `DISPUTE_ALREADY_RESOLVED` shows a message and reloads the lists. The body is `{ decision, refundTransferReference? }`.
- PIN unlock (Requirement 20.9): no admin endpoint lists orders with `pinLocked`, so the page has an "Unlock a PIN" card with an order id field and a confirm dialog that calls `POST /admin/orders/{id}/unlock-pin`. The seller sees the order is locked and tells support the order id. This is a known gap for the beta and a later admin list endpoint would replace it.
- Logout clears the admin token. Closing the tab clears it too, because it lives in sessionStorage.

## Security and hosting configuration

`vercel.json` (API origin shown as a placeholder that is replaced with the Render URL when deploying):

```json
{
  "rewrites": [{ "source": "/((?!assets/|.*\\..*).*)", "destination": "/index.html" }],
  "headers": [
    {
      "source": "/(.*)",
      "headers": [
        { "key": "Content-Security-Policy", "value": "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data: blob: https://res.cloudinary.com; connect-src 'self' https://API_ORIGIN https://api.cloudinary.com; font-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'" },
        { "key": "X-Content-Type-Options", "value": "nosniff" },
        { "key": "Permissions-Policy", "value": "camera=(self), microphone=(), geolocation=(), payment=()" }
      ]
    },
    { "source": "/((?!orders/).*)", "headers": [{ "key": "Referrer-Policy", "value": "strict-origin-when-cross-origin" }] },
    { "source": "/orders/(.*)", "headers": [
        { "key": "Referrer-Policy", "value": "no-referrer" },
        { "key": "X-Robots-Tag", "value": "noindex" } ] }
  ]
}
```

- `style-src 'self'` is enough because Tailwind builds to a CSS file and the code uses no inline `style` attributes. If a library forces inline styles during the build, add `'unsafe-inline'` to `style-src` only (Requirement 24.4).
- `script-src 'self'` works because Vite emits only external module scripts, with no inline script in `index.html`.
- Navigating to Flutterwave and `wa.me` is a normal link-out, which `form-action` and `connect-src` do not restrict.
- `.vercelignore` contains `stitch_kiosq_whatsapp_commerce_platform`, so the large PNGs are not uploaded. Vite does not copy the folder into `dist` either, because nothing imports it. The Vercel project sets the root directory to `frontend/kiosq`.
- Other rules: no `dangerouslySetInnerHTML` or `eval`, no logging of tokens, PINs or passwords (`console.*` is banned by ESLint in `src/` except `console.error` in the error boundary, which logs only the message), the order token only in the `X-Order-Token` header or the receipt link fragment, and the floor price only in `SellerProduct` and the product forms.
- The three order-page URLs and `/app`, `/admin` routes also get `<meta name="robots" content="noindex">` through `useNoIndex()`.

## Data Models

### TypeScript types to add to `src/types/api.ts`

The file already holds the order, dashboard, seller order, product, dispatch, admin and error types. Requirement 25.6 needs the auth, profile and product request bodies, and Requirement 23.3 needs the new field. Add the following (names mirror the backend records and raw-JSON field names read by the controllers):

```ts
// ---------- Auth ----------
export interface RegisterRequest { fullName: string; storeName: string; email: string; whatsappPhone: string; password: string }
export interface LoginRequest { identifier: string; password: string }        // email or phone
export interface AdminLoginRequest { email: string; password: string }
export interface SellerProfile {
  id: string; email: string; fullName: string; storeName: string; whatsappPhone: string
  bankName: string | null; accountNumber: string | null; accountName: string | null; createdAt: string
}
export interface SellerAuthResponse { token: string; profile: SellerProfile }
export interface AdminProfile { id: string; email: string }
export interface AdminAuthResponse { token: string; profile: AdminProfile }

// ---------- Seller profile and products ----------
export interface UpdateProfileRequest {
  fullName: string; storeName: string; whatsappPhone: string
  bankName?: string; accountNumber?: string; accountName?: string   // all three or none
}
export interface ProductInput {
  name: string; description: string; imageUrl: string
  askingPriceKobo: number; floorPriceKobo?: number; active?: boolean
}
export interface BatchProductsRequest { products: ProductInput[] }

// ---------- Buyer extras ----------
export interface InitiatePaymentResponse { checkoutLink: string }
export interface RecoverTokenRequest { buyerPhone: string }
export interface RecoverTokenResponse { accessToken: string }
export type DisputeReason = 'NOT_DELIVERED_OR_DELAYED' | 'NOT_AS_DESCRIBED' | 'DAMAGED' | 'OTHER'
```

Changes to existing types:

- `ReportIssueRequest.reason` becomes `DisputeReason`.
- `SellerOrderSummary` gains `productImageUrl?: string` (Requirement 23.3). `SellerOrderDetail extends SellerOrderSummary`, so it inherits the field and keeps its own `productImageUrl?: string` declaration compatible.
- A client-only `ApiErrorCode = ErrorCode | 'NETWORK_ERROR'` lives in `api/client.ts`, not in `api.ts`, because the server never sends it.
- The comment "No auth DTOs exist in the backend yet" is removed.

`SellerProduct`, `PublicProductView`, `OrderView` and the PIN field keep their current separation: the floor price appears only in `SellerProduct` and `ProductInput`, and the PIN only in `OrderView`.

### Browser storage

| Key | Store | Content | Removed when |
|---|---|---|---|
| `kiosq.seller.jwt` | localStorage | seller JWT | logout, any seller 401 |
| `kiosq.admin.jwt` | sessionStorage | admin JWT | logout, any admin 401, tab close |
| `kiosq.order.<orderId>` | localStorage | order token | order final state with no open action |

### Requirement 23: backend change

Files and edits:

1. `backend/kiosq/src/main/java/com/kiosq/order/dto/SellerOrderSummary.java`: add a component `String productImageUrl` at the end of the record (`..., Instant deliveredAt, String productImageUrl`). The class is already `@JsonInclude(NON_NULL)`, so a missing image is omitted from the JSON. Update the Javadoc line to say the component is the product image URL.
2. `backend/kiosq/src/main/java/com/kiosq/order/repository/SellerOrderQueryRepository.java`: in `LIST_SQL` add the column `p.image_url` to the select list (after `o.delivered_at`), and in `findVisible` pass `rs.getString("image_url")` as the new last constructor argument. The detail query already selects `p.image_url`.
3. Test updates for the changed constructor: `ResponseSecretsPropertyTest` (line near 222) and `SerialisationConventionsPropertyTest` (line near 67) pass `d.productImageUrl()` or a sample URL as the new argument. `SellerOrderQueryPropertyTest` compares the listed rows with the generated data, so it also asserts `actual.productImageUrl()` equals the product's image URL.
4. Test extension (Requirement 23.4): in `ResponseSecretsPropertyTest` the `SellerOrderSummary` check keeps asserting no PIN, token, payment reference, fee or floor price names, and adds `assertThat(sn).contains("productimageurl")` for an order with an image and a check that a summary with a null image has no `productImageUrl` key in its JSON.
5. No Flyway migration: `products.image_url` already exists.
6. `frontend/kiosq/src/types/api.ts`: add `productImageUrl?: string` to `SellerOrderSummary`. The `sync-api-types` hook should run on this change.

## Correctness Properties

*A property is a characteristic or behavior that should hold true across all valid executions of a system-essentially, a formal statement about what the system should do. Properties serve as the bridge between human-readable specifications and machine-verifiable correctness guarantees.*

PBT is applied only to four small pure modules: `lib/money.ts`, `lib/orderToken.ts`, `lib/tokenStore.ts` and the URL check in `lib/cloudinary.ts`. UI rendering, routing, the API client, canvas drawing, sharing and uploads are not suited to property tests and are checked with `pnpm lint`, `pnpm build` and manual runs.

### Property 1: Format shape

For any safe integer kobo value `k` from 0 up to and beyond the beta cap, `formatNaira(k)` starts with `₦`, groups the naira digits in threes with commas, contains a `.` followed by exactly two digits if and only if `k % 100 !== 0`, and the digits with separators and the dot removed equal `k` written in decimal (with the kobo digits only present when non-zero).

**Validates: Requirements 2.1, 2.2**

### Property 2: Money round trip

For any integer kobo value `k` from 0 to `BETA_CAP_KOBO`, `parseNairaToKobo(formatNaira(k))` returns `{ ok: true, kobo: k }`.

**Validates: Requirements 2.7**

### Property 3: Parser ignores commas and spaces

For any valid naira text with at most 2 decimals and any placement of commas and spaces inside it, `parseNairaToKobo` returns the same result as for the clean text, and a successful result equals the kobo value computed independently with `BigInt` from the digits.

**Validates: Requirements 2.3**

### Property 4: Invalid input is rejected

For any text that is blank, contains a character other than digits, commas, spaces, one `.` and one leading `₦`, starts with `-`, or has more than 2 digits after the decimal point, `parseNairaToKobo` returns `{ ok: false }` with a non-empty error message.

**Validates: Requirements 2.4, 2.5**

### Property 5: Cap is enforced

For any kobo value above `BETA_CAP_KOBO`, including values written with many digits, `parseNairaToKobo` of its naira text returns `{ ok: false }` and the error message contains `formatNaira(BETA_CAP_KOBO)`.

**Validates: Requirements 2.6**

### Property 6: Receipt link round trip and fragment only

For any order id and any non-empty token string (including reserved characters such as `#`, `?`, `&`, `=`, `+`, `%` and spaces), the link from `buildReceiptLink` contains no `?`, its parsed URL has an empty search string and a hash that starts with `#t=`, and `readTokenFromLocation(url.hash, url.search)` returns the original token.

**Validates: Requirements 14.2, 14.3**

### Property 7: Token is read from fragment or query

For any token, `readTokenFromLocation` returns the token when it is given only as `#t=<token>`, returns the token when it is given only as `?t=<token>`, and returns the fragment token when both are present with different values. For any hash and search without a `t` parameter it returns `null`. A token saved with `setOrder` for one order id is returned by `getOrder` for that id and for no other id.

**Validates: Requirements 14.1**

### Property 8: Cloudinary URL check

For any cloud name `c` (letters, digits, `-` and `_`) and any non-empty path suffix of URL-safe segments, `isCloudinaryUrl('https://res.cloudinary.com/' + c + '/image/upload/' + suffix, c)` is true. For the same URL, the check is false when any one of these changes is made: the cloud segment is replaced by a different name (including a name that has `c` as a prefix), the scheme is `http:`, the host is anything other than `res.cloudinary.com` (including `res.cloudinary.com.evil.example` and `res.cloudinary.com@evil.example`), a port is added, or the path after the cloud segment is not `/image/upload/`.

**Validates: Requirements 7.7, 25.3**

## Error Handling

`lib/errors.ts` exports `messageFor(error: ApiError, context?: string): string`. The table lists the user message for each code. A page may override a message for its own flow (for example the login page for 401).

| Code (HTTP) | User message | Where it applies |
|---|---|---|
| `NETWORK_ERROR` (0) | "No connection. Check your data and try again." | Anywhere; `ErrorState` with retry |
| `VALIDATION_ERROR` (400) | The server message, shown next to the form or field | Forms |
| `UNAUTHORIZED` (401) | Seller or admin: sign out and go to login. Login page: "Wrong details, try again". Order page: show "Get back into your order" | Anywhere |
| `FORBIDDEN` (403) | "You are not allowed to do this." Recover-token: "We could not match that phone number" | Anywhere, no retry |
| `RATE_LIMITED` (429) | "Too many tries, wait a minute" | Anywhere, no retry |
| `NOT_FOUND`, `PRODUCT_NOT_FOUND` (404) | "We could not find that." and a not-found page | Product page, order page, edit page |
| `CONFLICT` (409) | The server message (for example email or WhatsApp number already used) | Signup |
| `INVALID_TRANSITION` (409) | "This order has already moved on. Refresh to see where it is." with a reload button | Order actions |
| `ORDER_EXPIRED` (410) | "This order was not paid in time. Start again from the product link." | Pay, order page |
| `ORDER_LIMIT_EXCEEDED` (422) | "Orders are limited to ₦50,000 during the beta." (amount from `formatNaira(BETA_CAP_KOBO)`) | Checkout |
| `PRODUCT_LIMIT_EXCEEDED` (422) | "You can have at most 20 products." | Add products |
| `PAYMENT_INITIATION_UNAVAILABLE` (503) | "We could not start the payment. Try again." with a retry that repeats only the pay call | Checkout |
| `PAYMENT_VERIFICATION_UNAVAILABLE` (503) | "We could not check your payment yet. Try again in a moment." with retry | Order page |
| `PAYMENT_NOT_CONFIRMED` (409) | "We have not confirmed your payment yet." with "Check again" | Order page |
| `PAYMENT_REFERENCE_IN_USE` (409) | "This payment was already used. Contact support." | Order page |
| `PIN_INCORRECT` (422) | "That PIN is not right" and the input is cleared | Seller order detail |
| `ORDER_LOCKED` (423) | "This order is locked after 5 wrong tries. Contact Kiosq support to unlock it." and the input is disabled | Seller order detail |
| `PHOTOS_REQUIRED` (400) | "Add at least one photo for this reason." | Report an issue |
| `INSPECTION_WINDOW_CLOSED` (409) | "The time to report an issue has ended." and the report action is removed | Order page |
| `TRANSFER_REFERENCE_CONFLICT` (409) | "That reference is already used." | Admin mark paid and refund |
| `DISPUTE_ALREADY_RESOLVED` (409) | "This issue is already resolved." and the lists reload | Admin |
| `INVALID_FEE_CONFIGURATION`, `INTERNAL_ERROR` (500) | "Something went wrong on our side. Try again." with retry | Anywhere |

Other failure paths:

- Missing `VITE_API_BASE_URL`: the first request throws a developer error and `App` shows a full-page `DevConfigError`.
- Missing Cloudinary env vars: upload controls are disabled and `DevConfigError` explains which variable is missing (Requirement 7.4).
- Image rejected (type or size): message beside the picker, such as "Use a jpg, png or webp photo under 5 MB."
- Canvas export fails (tainted or unsupported): sharing falls back to caption and link, and the seller is told.
- A React error boundary around the routes shows "Something broke. Reload the page." and logs only `error.message`.
- Unknown route: a plain not-found page with a link home.

## Testing Strategy

**Property-based testing applies only to the four modules named in Correctness Properties.** The rest of the Frontend is UI, browser APIs and calls to external services (Cloudinary, Flutterwave, WhatsApp), where a property over generated inputs would not find more bugs than a few manual runs. It is therefore verified with `pnpm lint`, `pnpm build` (which runs `tsc -b`) and the manual checks below.

**Property tests** (`vitest` with `fast-check`, no `jsdom`):

- Files: `src/lib/money.test.ts`, `src/lib/orderToken.test.ts` (including the token store through an in-memory `Storage` fake), `src/lib/cloudinary.test.ts`.
- Each property is one `fc.assert(fc.property(...))` with `numRuns: 100` or more.
- Each test carries a tag comment in this format: `// Feature: 03-mvp-web-frontend, Property <n>: <property title>`.
- Generators: integers for kobo, `fc.uuid()` for order ids, `fc.string({ minLength: 1 })` plus a reserved-character arbitrary for tokens, `fc.stringMatching(/^[A-Za-z0-9_-]{1,30}$/)` for cloud names, and mutation arbitraries for the URL check.

**Example tests** (same files, a handful each):

- `formatNaira(0)`, `formatNaira(2800000)` is `₦28,000`, `formatNaira(2800050)` is `₦28,000.50`.
- `parseNairaToKobo('50,000')` is 5,000,000 and `'50,000.01'` is rejected as above the cap.
- `isCloudinaryUrl` rejects `https://res.cloudinary.com@evil.example/demo/image/upload/a.jpg` and accepts a real-shaped URL.
- Token store: `setOrder`, `clearOrder`, then `getOrder` is `null`; seller and admin keys use different stores.

**Manual checks** (done once per P1 group, recorded in the task list):

1. Walk the MVP loop on a 390px viewport against a dev backend: sign up, add 3 products with photos, share, buy, pay with Flutterwave test mode, see PIN, dispatch, enter PIN, confirm, admin mark paid.
2. Order page after Flutterwave return in a fresh tab with the receipt link: the address bar loses the fragment, and the network tab shows no token in any URL.
3. Each error-code row that has a distinct screen (PIN wrong, locked, window closed, rate limited).
4. Response headers on a Vercel preview match `vercel.json`, and `/orders/*` has `Referrer-Policy: no-referrer`.
5. Search the built `dist` for `cloudinary` API keys, `lh3.googleusercontent.com`, `cdn.tailwindcss.com` and `fonts.googleapis.com`; none may appear.

**Backend:** extend the existing property tests for Requirement 23 as listed in the backend change section, then run `mvn test`. The `*IT` tests need Docker.

## Build order

The task list follows the requirements' order. P1 first, P2 last.

1. **Foundations (Requirements 1 to 3, 24, 25):** install dependencies, set up Tailwind and fonts, `vercel.json` and `.vercelignore`, ESLint rules, `lib/config.ts`, `lib/money.ts` and its tests, `tokenStore`, `api/client.ts`, `useAsync`, shared components, route table with `RequireSeller` and `RequireAdmin`, extended `types/api.ts`.
2. **Backend change (Requirement 23):** small, independent, and done before the order list page so the thumbnails work.
3. **Seller path (Requirements 4 to 12, 17 to 19):** landing, signup and login, dashboard, profile, image pipeline and its URL-check tests, add products, products list, edit product, single share (`share.ts`, `ShareSheet`), product page with owner view, orders list, order detail with dispatch and PIN.
4. **Buyer path (Requirements 13 to 16):** `orderToken.ts` and its tests, checkout sheet, order page with PIN card, confirm, report an issue, recover access.
5. **Admin (Requirement 20):** login, payouts, disputes, PIN unlock.
6. **Hardening (Requirements 24, 25):** header check on a preview deploy, `dist` scan, final `pnpm lint` and `pnpm build`, manual walk-through.
7. **P2 (Requirements 21, 22):** `collage.ts` and bulk `ShareSheet`, then the `ComingSoon` wrapper polish and `/p/:productId/offer`. The `ComingSoon` component itself is built in step 1 because P1 pages use it.

**Risks to watch**

- Resolved (D-009): `PublicProductView` has no buyer fee field, so the checkout sheet shows only the item price on the details step and renders the real fee and total from `GET /orders/{id}` on the review step, before payment. No backend change and no frontend fee constant.
- No admin endpoint lists PIN-locked orders. The order id field is the beta workaround.
- The beta cap is a constant in `lib/config.ts` and the backend value is configurable, so the two can drift. The server stays the authority and its `ORDER_LIMIT_EXCEEDED` message is shown whenever it disagrees.
- The Vercel CSP carries the Render origin as text. A wrong origin blocks every API call, so the preview check in step 6 is required.
