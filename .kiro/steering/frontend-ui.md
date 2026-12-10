---
inclusion: fileMatch
fileMatchPattern: 'frontend/**'
---
# Frontend UI rules (frontend/kiosq)

> **v1.1 transition.** Kiosq is moving to v1.1 (seller storefronts). The section "v1.1 changes" at the end of this file lists rules that are retired, changed or added. New v1.1 code follows that section. Existing v1.0 behaviour stays as written here until its replacement ships to production. Release rules are in release-process.md.

Design source: `frontend/kiosq/stitch_kiosq_whatsapp_commerce_platform/` (code.html, screen.png per screen, and `ink_paper_commerce/DESIGN.md` for the design system). It is reference only. Rebuild each screen in React + TypeScript + Tailwind v4. Read product.md (MVP loop, copy rules) and security.md first.

## What not to copy from the Stitch HTML
- The Tailwind CDN script, inline `onclick` handlers, and `lh3.googleusercontent.com` images. Use the installed Tailwind, React handlers and our own assets or Cloudinary.
- Google Fonts and Material Symbols CDN. Self-host Plus Jakarta Sans (only the weights used) and use inline SVG icons.
- Any number, claim or name that is invented (see Copy rules in product.md).

## Screen map
| Stitch screen | Route | Backend | Status |
|---|---|---|---|
| kiosq_landing_page | `/` | none | MVP, with the Coming Soon and copy fixes below |
| (new, not in Stitch) sign up and log in | `/signup`, `/login` | `POST /auth/register`, `POST /auth/login` | MVP, must take under 60 seconds |
| seller_dashboard | `/app` | `GET /seller/dashboard`, `GET /seller/products`, `GET /seller/orders` | MVP for the four server-computed numbers, products and orders. Views, offers, AI card, catalog link are Coming Soon |
| add_product | `/app/products/new` | `POST /seller/products`, `POST /seller/products/batch` | MVP (photo, name, price, floor price, description, share). AI parts are Coming Soon |
| (new) product edit | `/app/products/:id` | `PUT /seller/products/{id}` | MVP |
| (new) seller order detail with PIN entry | `/app/orders/:id` | `GET /seller/orders/{id}`, `POST .../dispatch`, `POST .../deliver` | MVP, no Stitch design yet |
| (new) profile and payout details | `/app/profile` | `GET/PUT /seller/profile` | MVP |
| buyer_product_page | `/p/:productId` | `GET /products/{id}` | MVP. Make Offer, rating, orders fulfilled, stock count, material table, location are Coming Soon or hidden |
| (new) buyer checkout sheet | on `/p/:productId` | `POST /orders`, `POST /orders/{id}/pay` | MVP, no Stitch design yet. Collects name, phone, delivery address |
| escrow_payment_tracking | `/orders/:orderId` | `GET /orders/{id}`, `confirm-delivery`, `disputes`, `return-rules`, `recover-token` | MVP, with the PIN card, report-issue form and "get back into your order" added |
| (new) seller storefront | `/s/:sellerId` | `GET /stores/{sellerId}` | MVP |
| (new) admin payouts and disputes | `/admin` | `/admin/**` | MVP, plain functional UI, admin login at `/admin/login` |
| brand logo screens | assets | none | Use as logo files |

## Coming Soon rule (suspended for the beta)
- The beta UI shows no Coming Soon cards or disabled controls. Only features that work are shown. The rules below apply again if Coming Soon items return.

- Every Stitch screen or control outside the MVP loop still renders, so the product feels whole. It is disabled and marked "Coming Soon".
- Use one shared `<ComingSoon>` wrapper or pill. The control gets `aria-disabled="true"` and is not focusable as an action. Inputs and send buttons are `disabled`. Tapping does nothing and makes no network call.
- Anything inside a Coming Soon area that looks like data (offers, counter prices, views, ratings) must be labelled "Sample" or removed. Never show invented numbers as if they were real.
- Remove the Coming Soon wrapper only when its backend spec is built and shipped.

## Data rules
- A screen shows only fields the API returns. If a Stitch element needs a field we do not have, hide it or mark it Coming Soon. Fields with no backend today: compare-at price (strikethrough), stock count, seller rating, orders fulfilled, seller location, online status, delivery partner, waybill, view counts, offers, dispatch deadline, storefront slug.
- Dashboard numbers come from `GET /seller/dashboard` only: money locked in escrow, money ready for payout, orders awaiting a PIN, deals completed. The server computes them in SQL over all of the seller's orders. Do not add up the order list in the browser (it holds only the 100 latest). "Ready for payout" means released and waiting for the admin transfer, not money the seller can withdraw.
- Store name comes from `sellerStoreName`. Never show seller email, phone, bank or id to buyers.

## Money
- The API sends every amount as an integer in kobo (fields end in `Kobo`). The UI must ALWAYS turn kobo into naira (₦) with the one shared helper `formatNaira(kobo)` in `src/lib/`. Never show a raw kobo number to a user, never format money inline with `/100`, `toFixed` or template strings, and never write a second formatter. Input goes the other way through `parseNairaToKobo`. Types keep the `Kobo` suffix so a raw value is easy to spot in review.
- Display with `formatNaira(kobo)`: integer kobo to `N28,000` (kobo digits only when not zero). Naira input goes through `parseNairaToKobo(text)`, which strips commas and spaces, accepts at most 2 decimals, and uses string math. Reject anything else. Reject prices above the beta cap (N50,000, from config) with a clear message.
- The asking price on the buyer page comes from the API (`priceKobo`). The checkout never sends a price.

## Add product flow (1 to 20 at once)
1. Seller picks one or many photos (camera or gallery). Show a row per photo with name, asking price, optional floor price and description.
2. Each photo is resized to 1600px on a canvas, re-encoded (strips EXIF), and uploaded to Cloudinary with the unsigned preset. The upload URL and preset come from `import.meta.env.VITE_CLOUDINARY_CLOUD_NAME` and `VITE_CLOUDINARY_UPLOAD_PRESET`. If either is missing, show a clear developer error and disable the upload button. Never hardcode them. Upload at most 3 at a time, show per-photo progress, and let the seller retry only the failed ones.
3. When every photo has a Cloudinary URL, send one request: single product to `POST /seller/products`, two or more to `POST /seller/products/batch` (atomic, 1 to 20). If the API rejects the batch, nothing was created. Show the error against the item index it names, keep the uploaded URLs, and let the seller fix and resend.
4. The seller can hold at most 20 products in total, active or not. Show "N of 20 used". At the limit, disable adding and say why.
5. Floor price is optional. Left empty, it equals the asking price. The field says buyers never see it. The sentence about AI haggling to the floor is Coming Soon.
6. "Save as Draft" saves the product with `active: false`. "Save and Share" saves it, then opens the share sheet.

## Canvas stickers and collages (client side only)
- Sticker: draw the label on the product photo on a canvas (position bottom corner, high contrast, readable at WhatsApp preview size). The label is the constant `STICKER_LABEL = "Transactions protected by Kiosq"`, defined once. Do not use "Verified Stock".
- Collage: 1 to 4 products chosen by the seller, never repeating a photo to fill a slot. 1 product uses the single-product share. 2 products: a 2-panel split. 3 products: 1 large tile and 2 small tiles. 4 products: a 2x2 grid. More than 4 selected: ask the seller to trim to 4, or offer a random pick of 4. Exported as a JPEG or WebP under 1 MB. Built from the in-memory photos or from Cloudinary URLs loaded with `crossOrigin="anonymous"`.
- Never draw the floor price, a PIN, or any token on stickers or collages. The asking price and the product link are fine.
- Share through the Web Share API with the file when supported (`navigator.canShare({files})`). If not, download the image and open `https://wa.me/?text=<encoded caption and link>`. Single product: image plus that product's caption. Bulk: collage first, with the general caption on that first image only.
- Captions are built from a template using the product name, asking price and link. They are not AI generated in the MVP. The product link is `<frontend origin>/p/<productId>`.

## Buyer flow
1. `/p/:productId` shows photo, name, description, price, store name, and how escrow works in plain words.
2. "Buy" opens a sheet with name, Nigerian phone and delivery address. Submit calls `POST /orders`, stores the token (security.md), then `POST /orders/{id}/pay`, then sends the browser to the returned checkout link. Before leaving, the sheet shows "Save your receipt link" (copy or share-to-self) because the receipt link is the buyer's backup.
3. Flutterwave returns the buyer to `/orders/:orderId`. On load the page first checks the URL for a receipt token (`#t=` or `?t=`), saves it and strips it from the address bar, then loads the order with the stored token. If there is no token or it is rejected, show "Get back into your order" with a phone field that calls `recover-token`. The API confirms the payment itself, so show "Checking your payment" while it loads and a retry on 503.
4. The order page shows: a status chip, the 4-digit PIN card with "Give this PIN to the delivery person only when you have your item" (PAID and DISPATCHED), milestones, the inspection deadline, "Confirm delivery and release funds", "Report an issue" (only while DELIVERED and before the deadline, with return rules shown first), and the final state.
5. The Stitch bank-transfer vault card (account number, copy button, Wema Bank) is removed. We do not take transfers.

## UI style
- Follow DESIGN.md: paper `#FAFAFA`, ink `#0A0A0A`, 2px black borders, pill buttons at least 48px high, 12 to 16px card corners, no gradients, no blur shadows. The optional 2px hard offset line is allowed on primary actions. Plus Jakarta Sans.
- Kiosq green is our positive and trust accent, used broadly: WhatsApp share buttons, success toasts, verified and escrow status badges, active tab and filter highlights, and confirmed steps. Brand green is `#25D366`. The darker `#15803D` (wash `#DCFCE7`) is for text and borders on light backgrounds where `#25D366` would not reach 4.5:1 contrast. This overrides DESIGN.md, which reserved green for escrow states only.
- Green never carries meaning alone: pair it with an icon and words. Error and warning states stay red or amber, never green. Do not use green for destructive or neutral actions. Primary buttons stay black ink with white text. Text on `#25D366` is black or white, whichever passes 4.5:1.
- Touch targets at least 44px. Every list and page has loading, empty and error states. Keep pages light: Cloudinary `f_auto,q_auto,w_<width>`, lazy-load below the fold, no autoplay.
- Plain English. "Delivery person", never "rider".

## v1.1 changes

These apply to `frontend/kiosq` (seller app, admin, buyer product and order pages). The storefront UI lives in the separate `kiosq-storefront` repo and is not edited from here.

- Product form: category, "Show on my store" toggle, stock with a "Don't track stock" option, and variants (options such as Size or Colour with values, and per-variant price and stock).
- Profile: a "Storefront" section (store address/slug, colour, banner, description, announcement, WhatsApp button, public contact links, vacation mode). Admin: a storefront approvals list (approve, suspend, custom domain).
- `/p/:productId` (WhatsApp links) must handle products with variants: a variant picker, per-variant price and stock, sold-out states. Old links must keep working.
- Checkout sheet: email is required.
- Buyer order page: show the line items (name, variant, quantity, price), and a "Back to {store}" link when the order came from a storefront.
- Seller order screens: show line items and the buyer's email once paid.
- Data rules: "stock count" and "storefront slug" now have backends. Delivery fields arrive with the delivery spec.
