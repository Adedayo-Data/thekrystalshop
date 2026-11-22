---
inclusion: always
---
# Product: Kiosq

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
