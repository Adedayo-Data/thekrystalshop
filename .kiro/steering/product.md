---
inclusion: always
---
# Product: Kiosq

> **v1.1 transition.** Kiosq is moving to v1.1 (seller storefronts). The section "v1.1 changes" at the end of this file lists rules that are retired, changed or added. New v1.1 code follows that section. Existing v1.0 behaviour stays as written here until its replacement ships to production. Release rules are in release-process.md.

## Purpose
Kiosq is an escrow trust layer for chat commerce. Small sellers who sell through WhatsApp and Instagram share a product link. The buyer pays into escrow in naira, and the money is released to the seller only when the deal completes. This protects the buyer from scams and the seller from false disputes.

Mission: make the tools big platforms use available to small sellers so they make more sales.

## Target users
- Sellers: Nigerian chat-commerce sellers (fabrics, fashion, perfumes, bags, shoes). Typical items cost N1,000 to N100,000 and above. Phone-first, low data, no technical background.
- Buyers: people who buy from them on WhatsApp or Instagram. They open a link and pay. No account needed.
- Focus: Nigeria only for now. Prices and payments are in naira.

## The MVP loop (the only thing we are shipping first)
1. Merchant signs up in under 60 seconds. No bank details at signup.
2. Merchant adds 1 to 20 products. Photos upload straight from the phone to Cloudinary. The app draws a "Pay Safe with Kiosq" sticker and a collage of 2 to 4 products on a canvas, in the browser.
3. Merchant shares the product link or collage to WhatsApp.
4. Buyer opens the link, enters name, phone and delivery address, and pays through Flutterwave. No buyer account. The order is guarded by the X-Order-Token.
5. Money is held in escrow. The buyer sees a 4-digit delivery PIN.
6. Merchant marks the order dispatched, then enters the buyer's PIN on delivery.
7. The 24-hour inspection window runs. The order becomes releasable and an admin pays the merchant out manually.

Merchant bank details are added later in the profile screen, before the first payout is due. A missing bank account never blocks a buyer from paying.

## Core features (priority order)
1. Escrow (money held until delivery is confirmed)
2. Share to WhatsApp. Two ways:
   - Single product: share the product image with a caption specific to that product.
   - Bulk share: the app builds a collage of 2 to 4 selected products (layout fits the count, no repeated photos; 1 product falls back to single share) plus the general caption. The collage is the first image in the WhatsApp status queue, because the WhatsApp share API only lets us attach a caption to the first image. The text box applies only to that first image.
3. AI haggling within a seller-set floor price (NOT in the beta MVP, not shown in the UI at all)
4. Storefront: a minimal public seller page at /s/<sellerId> (GET /api/v1/stores/{sellerId}), used by the bulk-share caption

## Beta MVP: in scope
- Seller signup, login, and a minimal profile screen for store name, WhatsApp number and payout bank details
- Create and edit products, 1 to 20 at a time, maximum 20 per seller. Fields: photo, name, asking price, description, and an optional floor price.
- The floor price is private to the seller and never shown to buyers. It is optional: when left empty it equals the asking price. It is used by AI haggling later.
- Public product page by link, no login for buyers
- Buyer pays through Flutterwave
- Order lifecycle with delivery PIN and a 24-hour inspection window (see escrow-rules.md)
- Seller order list and order detail, and a lean dashboard summary (money held in escrow, ready for payout, orders waiting for a PIN, deals completed)
- Report an issue (reason, photos, note)
- Founder admin page: payout queue and dispute list
- Share product link and collage to WhatsApp

## Coming Soon (visible in the UI, disabled, no backend)
These screens come from the Stitch designs. We keep them so the product feels complete, but they do nothing yet. See frontend-ui.md for the exact rule.
- Ara AI haggling: the buyer "Make Offer" button and modal, the negotiation chat screen, the seller "AI Assistant" card and toggle
- AI auto-fill of the product title from a photo, and AI "Regenerate copy" for captions
- Seller dashboard views, offers and growth charts, and the "Offers" filter (the four money and order counts above are real and in scope)
- "Share entire catalog" storefront link
- Seller ratings, orders fulfilled, location and online status on the buyer page
- Buyer chat with an escrow officer

## Out of the MVP
Supplier/reseller split payments, transactions page and credit-ledger features, delivery-person link page, public seller profile page, wallet, international payments, mobile app, password reset, notifications.

A buyer who loses the order link can get back in two ways: a shareable receipt link they saved, or a phone-number recovery on the order page (rate limited, and not available while the order is PAID or DISPATCHED, so the receipt link is the buyer's real backup).

## Principles
- Simple wording. Say "delivery person", never "rider".
- Money correctness beats features. When unsure, stop and ask.
- Fees are configurable. Beta: buyers pay a "Buyer Protection" fee on top of the item price (2.5%, minimum ₦100). Sellers pay nothing and receive 100% of their sale price.
- Beta orders are capped at N50,000 (configurable). A product priced above the cap is rejected when it is created, and the add-product form must say so.

## Copy rules (claims we can back up)
Never write any of these in the UI, captions, stickers or marketing, even if a Stitch screen does:
- "100% risk free", "zero chargebacks", "100% refundable", "100% protected"
- Any statement that funds are insured, NDIC-insured, CBN regulated or held in a "Central Bank licensed" vault. We use Flutterwave checkout and manual payouts, and we are not a bank.
- A dedicated escrow account number or "Wema Bank / Kiosq vault". Buyers pay through Flutterwave checkout, not by transfer to us.
- Instant or "within 3 minutes" payout. Payouts are manual in the beta.
- Invented numbers: seller counts, deal counts, ratings, "orders fulfilled", testimonials, stock counts ("3 bundles left"), "Live System".
- "Rider". Use "delivery person".
Allowed: "Your money is held in escrow until you confirm delivery", "Pay safe with Kiosq", "Transactions protected by Kiosq". Beta: the buyer pages do not state the auto-release rule in so many words, but always show the 24-hour inspection deadline. Landing copy is seller-focused and must not promise instant payouts.
The canvas sticker and landing badge say "Transactions protected by Kiosq". Do not use "Verified Stock": we do not verify stock.

## Beta success targets
5 sellers and 10 completed real deals by November 26, 2026.

## v1.1 changes

Decided by the founder. Target window for v1.1: 3 to 5 weeks from 8 December 2026 (late December 2026 to mid January 2027). Planning documents (local, not in git): `docs/roadmap-v1.1-storefronts.md` and `docs/go-live-v1.1-checklist.md`.

### Purpose (replaces the v1.0 Purpose paragraph)
Kiosq is a suite of tools that helps people who sell online, and people who want to start, sell more. Escrow, sold to the buyer as Buyer Protection, is one feature of that suite. It exists because buyers are afraid to pay for goods they have not seen, and a scared buyer is a lost sale. It is not the product itself.

### Principles (added)
- We build for many kinds of sellers (fashion, shoes, wigs, fabric, perfumes, food, beauty and more), not for one store. Choose what is easiest for the seller and their buyer, never what is easiest for us. If the solution does not make the seller's life easier, we do not have a product.
- Kiosq supports the relationship between a seller and their customers. It must never get in the way of it.
- Money correctness and security stay above features. Every money movement and money decision is audited and traceable.

### New in v1.1 (in scope)
- Branded multi-tenant storefronts on `{slug}.usekiosq.shop`, and custom domains (set by an admin first, self-serve later). Rendered by the separate `kiosq-storefront` app. Core (this repo) is the single source of truth.
- A cart and multi-item orders. One checkout is one store, one order and one escrow.
- Product variants (size, colour, length and so on), each with its own stock and optional price. Required: many products cannot be sold without them.
- Stock tracking with automatic depletion and seller top-ups. Sellers who do not know their stock (dropshippers, made to order) can switch tracking off.
- Product categories, visibility on the storefront, and memorable product slugs.
- Delivery options chosen by the seller, with delivery fees in checkout. Needs its own spec before any code.
- Buyer email is **required** at checkout. The seller sees the buyer's contact details for their own paid orders.
- Buyer accounts on a seller's store. Accounts belong to one store.
- Store branding and settings: theme, colours, banner, description, announcement, WhatsApp button, public contact links.

### Later (after v1.1)
- Buyer Protection becomes optional. A buyer who takes it gets escrow. A buyer who declines pays the seller directly. Needs a settlement spec and legal advice first. Until then every order is a protected (escrow) order.
- Self-serve custom domains, reviews, discount codes, Jade AI store building.

### Retired or changed v1.0 rules (take effect when the feature ships)
- "The buyer ... No buyer account": buyers can create an account on a store.
- "enters name, phone and delivery address": buyers also enter email (required).
- The out-of-MVP list: "public seller profile page" is replaced by storefronts. "Notifications" will be partly in scope (order emails).
- Copy rule on stock counts: real, tracked stock may be shown (for example "Only 2 left"). Invented counts stay forbidden.
- Copy rule wording: "Pay safe with Kiosq" and "Transactions protected by Kiosq" stay correct while every order is protected. When protection becomes optional, they may only describe protected orders.
- The "Beta success targets" date (26 November 2026) has passed. The founder sets new targets.

### Seller sign-up and login (when `passwordless-login` ships)
- Sellers join and log in with Google or an emailed 6-digit code. There is one screen for both: a new email becomes a store only after the right code is typed. No password to choose or forget.
- A seller stays signed in for up to 60 days of use. Changing payout bank details asks for a fresh emailed code, because money moves from there. Sellers can log out of all devices from the profile page.
- MVP loop step 1 ("Merchant signs up in under 60 seconds") now means: email, code, done. Store name and WhatsApp number are added on the profile page right after.
