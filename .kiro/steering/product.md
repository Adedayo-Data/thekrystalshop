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

## Core features (priority order)
1. Escrow (money held until delivery is confirmed)
2. AI haggling within a seller-set floor price (NOT in the beta MVP)
3. Share to WhatsApp (We are sharing the product to Whatsapp in two way. The seller can either decide to share a single product which allows them to share the product image and the caption specific to that product. If the seller decides to bulk share, it would mean that the system would create a collage of 4 random products and attached the general caption and this would be the first image to be shared on the image queue sharing to Whatsapp. The reason for this is that, Whatsapp share API won't allow us write captions for every product when sharing in bulk. The textbox is only for the first image in Whatsapp status bulk sharing)
4. Storefront (product page plus the seller's other products)

## Beta MVP: in scope
- Seller signup, login and payout bank details
- Create and edit a product (photo, name, asking price, floor price, description). Asking price and floor price are both required. The floor price is private to the seller, never shown to buyers, and is used by AI haggling later.
- Public product page by link, no login for buyers
- Buyer pays through Flutterwave
- Order lifecycle with delivery PIN and a 24-hour inspection window (see escrow-rules.md)
- Report an issue (reason, photos, note)
- Founder admin page: payout queue and dispute list
- Share product link to WhatsApp

## Out of the MVP
AI haggling, supplier/reseller split payments, transactions page and credit-ledger features, delivery-person link page, seller profile page, wallet, international payments, mobile app.

## Principles
- Simple wording. Say "delivery person", never "rider".
- Never claim bank insurance or "100% risk free".
- Money correctness beats features. When unsure, stop and ask.
- Beta fees are zero but fees must be configurable.

## Beta success targets
5 sellers and 10 completed real deals by November 26, 2026.
