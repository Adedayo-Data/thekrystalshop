---
inclusion: always
---
# Escrow rules

> **v1.1 transition.** Kiosq is moving to v1.1 (seller storefronts). The section "v1.1 changes" at the end of this file lists rules that are retired, changed or added. New v1.1 code follows that section. Existing v1.0 behaviour stays as written here until its replacement ships to production. Release rules are in release-process.md.

## Order states and allowed transitions
CREATED -> PAID -> DISPATCHED -> DELIVERED -> RELEASABLE -> PAID_OUT
- CREATED: order made, buyer has not paid. Expires to EXPIRED after 30 minutes unpaid.
- PAID: payment verified with Flutterwave. Money is held. A 4-digit delivery PIN is generated and shown only to the buyer.
- DISPATCHED: seller marks the item sent (optional packed-item photo, and who is delivering: seller, someone they trust, or a courier).
- DELIVERED: the correct PIN is entered. The 24-hour inspection window starts now.
- RELEASABLE: the window ended with no dispute, or the buyer tapped "Confirm delivery and release funds". In the case where the window ended with no dispute, before funds are released to the seller the buyer has to be asked if everything is cleared on their end. Beta: no confirmation requests are sent (RELEASE_MAX_CONFIRMATION_REQUESTS=0), so the 24-hour window is the only rule. The buyer can confirm early or report an issue.
- PAID_OUT: an admin paid the seller and recorded the transfer reference.
- DISPUTED: the buyer reported an issue during the window. Payout is paused. An admin resolves it to REFUNDED or RELEASABLE.
- REFUNDED: an admin returned the money to the buyer and recorded it.
- CANCELLED / EXPIRED: never paid.
Any transition not listed above must be rejected. Every transition writes a ledger or audit entry.

## Rules
- Delivery PIN: the buyer gives it to whoever delivers. The seller or delivery person enters it. Maximum 5 wrong attempts, then lock the order and require an admin.
- The buyer can report an issue only inside the 24-hour window. Reasons: not delivered or delayed, not as described, damaged, something else. Photos are required except for "not delivered".
- Return rules shown to the buyer before reporting: the buyer pays return transport, and the item must come back unbroken and in original condition.
- Auto-release is computed lazily. A scheduled job runs every 5 minutes AND on every startup, and moves any overdue DELIVERED order to RELEASABLE. To let the database sleep, a 5-minute check skips the database when no order has been created or changed state since the last pass (counted after commit by `OrderActivity`) and nothing is due yet (the earliest unpaid expiry and inspection deadline are remembered after each pass). A full pass still runs at startup, after any failed pass, and at least every `kiosq.release.max-idle-skip` (6 hours). Any new code that creates orders or sets an expiry or deadline must go through `OrderService.create` or `OrderStateMachine`, or call `OrderActivity.changed()`.
- Fees: buyerFeeBps, sellerFeeBps and minFeeKobo are configuration. Beta values: buyerFeeBps 250, minFeeKobo 10000, sellerFeeBps 0. The fee is floor(price x bps / 10000), raised to the minimum, and is added to the buyer's total. The seller fee, when above 0, is taken from the payout. The public product response carries the server-computed buyerFeeKobo and totalKobo, and the UI labels the fee "Buyer Protection".
- Beta limit: maximum order value N50,000 (configurable).
- Manual payout queue: shows RELEASABLE orders with the seller's bank details. Marking PAID_OUT needs a transfer reference and is idempotent.

## Never
- Never release or refund money automatically without the state rules above.
- Never trust an amount, price or order status sent by the client.
- Never show the floor price or the PIN to the wrong party.

## What each screen may show
- Buyer order page: the delivery PIN in PAID and DISPATCHED only, with the right order token. Show the milestones Paid, Dispatched, Delivered, Released. Show the inspection deadline once DELIVERED.
- Seller order screens: buyer name, phone and address once the order is paid. Never the PIN, the access token or the payment reference. The seller asks the buyer (or delivery person) for the PIN and types it in.
- Payout wording: payouts are manual. Never promise instant or timed payouts. Say "Waiting for payout" for RELEASABLE.
- Never show a bank account number for the buyer to pay into. Payment happens on Flutterwave's page.
- No waybill, tracking number or delivery fee exists in the data model. Do not show them.

## v1.1 changes

### Still true
The state machine, the PIN rules, the 24-hour inspection window, auto-release, disputes, manual payouts and the "Never" list stay exactly as above for every protected (escrow) order. Every v1.1 order is a protected order until optional Buyer Protection ships.

### Added
- An order can hold many lines from **one** store (`order_items`). `item_price_kobo` is the sum of the line totals. The ledger stays one set of entries per order.
- The Buyer Protection fee is computed once on the item subtotal (until the delivery spec says otherwise).
- Stock is reserved when an order is created and returned in the same transaction when the order becomes EXPIRED or CANCELLED. A payment that arrives after expiry stays "flagged for review", and the flag must say that stock may have been released.
- The beta order cap applies to the order's item subtotal.
- Seller order screens show the buyer's email (like name, phone and address) once the order is paid. Still never the PIN, the access token or the payment reference.
- Every admin money action (mark paid out, refund, resolve dispute) records the actor, the reference and a reason, and is idempotent.

### Retired or changed (when the feature ships)
- "No waybill, tracking number or delivery fee exists in the data model. Do not show them." is retired when the delivery spec ships. Delivery method, delivery fee and later tracking will exist. Until that spec is approved, do not add delivery money to orders.
- The payout amount and the `total = item price + buyer fee` rule change when delivery fees exist. Both changes need property tests and the founder's review.

### Later
Optional Buyer Protection: a buyer who declines pays the seller directly, with no escrow, PIN-gated release or Kiosq dispute. These rules then apply to protected orders only. Direct orders get their own rules in a separate spec, and the two must never be mixed in code, ledger or screens.
