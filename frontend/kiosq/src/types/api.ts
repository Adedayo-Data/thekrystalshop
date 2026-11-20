// Types mirroring the backend DTOs (backend/kiosq/src/main/java/com/kiosq/**/dto) and the ErrorCode enum.
// Money is integer kobo. Timestamps are ISO-8601 UTC strings. Types only, no runtime code.

// ---------- Shared enums ----------

export type OrderState =
  | 'CREATED'
  | 'PAID'
  | 'DISPATCHED'
  | 'DELIVERED'
  | 'RELEASABLE'
  | 'PAID_OUT'
  | 'DISPUTED'
  | 'REFUNDED'
  | 'CANCELLED'
  | 'EXPIRED'

export type DeliveryMethod = 'SELLER' | 'TRUSTED_PERSON' | 'COURIER'

export type DisputeStatus = 'OPEN' | 'RESOLVED_REFUND' | 'RESOLVED_RELEASE'

// ---------- Auth ----------
// No auth DTOs exist in the backend yet.

// ---------- Public ----------

/** What a buyer may see about a product. No floor price, by design. */
export interface PublicProductView {
  id: string
  name: string
  description: string | null
  imageUrl: string
  priceKobo: number
  sellerStoreName?: string
}

// ---------- Buyer ----------

/** POST /api/v1/orders body. No price, fee, state or email field. */
export interface CreateOrderRequest {
  productId: string
  buyerName: string
  buyerPhone: string
  deliveryAddress: string
}

/** Returned once at order creation. accessToken is the X-Order-Token; store it, never show or log it. */
export interface CreateOrderResponse {
  orderId: string
  accessToken: string
  totalKobo: number
  expiresAt: string
}

/** The buyer's order view (@JsonInclude NON_NULL, so absent values are omitted). */
export interface OrderView {
  orderId?: string
  state?: OrderState
  productId?: string
  itemPriceKobo: number
  buyerFeeKobo: number
  totalKobo: number
  buyerName?: string
  deliveryAddress?: string
  deliveryMethod?: DeliveryMethod
  createdAt?: string
  expiresAt?: string
  paidAt?: string
  dispatchedAt?: string
  deliveredAt?: string
  inspectionDeadline?: string
  /** Present only while PAID or DISPATCHED with a valid order token. */
  deliveryPin?: string
  /** Current product name. Omitted when the product data is missing. */
  productName?: string
  /** Current product image URL. Omitted when missing. */
  productImageUrl?: string
  /** Current store name of the seller. Omitted when missing. */
  sellerStoreName?: string
}

export interface ReportIssueRequest {
  reason: string
  note?: string | null
  photoUrls: string[]
}

export interface BuyerActionResponse {
  orderId: string
  state: OrderState
  /** Set only when an issue was reported. */
  disputeId: string | null
}

export interface ReturnRulesResponse {
  rules: string[]
}

// ---------- Seller ----------

/** GET /api/v1/seller/dashboard. Kobo amounts and counts only. */
export interface DashboardSummary {
  availablePayoutKobo: number
  lockedInEscrowKobo: number
  awaitingPinCount: number
  dealsCompletedCount: number
}

export interface SellerOrderSummary {
  orderId: string
  productId: string
  productName: string
  state: OrderState
  totalKobo: number
  buyerName: string
  createdAt: string
  paidAt?: string
  dispatchedAt?: string
  deliveredAt?: string
}

export interface SellerOrderDetail extends SellerOrderSummary {
  buyerPhone: string
  deliveryAddress: string
  deliveryMethod?: DeliveryMethod
  inspectionDeadline?: string
  productImageUrl?: string
  payoutKobo: number
  pinLocked: boolean
}


/** Seller-only product view. The only type allowed to carry floorPriceKobo. */
export interface SellerProduct {
  id: string
  name: string
  description: string
  imageUrl: string
  askingPriceKobo: number
  floorPriceKobo: number
  active: boolean
  createdAt: string
}

export interface DispatchRequest {
  deliveryMethod: DeliveryMethod
  packedPhotoUrl?: string | null
}

export interface DispatchResponse {
  orderId: string
  state: OrderState
  deliveryMethod: DeliveryMethod
  dispatchedAt: string
}

export interface DeliverRequest {
  pin: string
}

export interface DeliverResponse {
  orderId: string
  state: OrderState
  deliveredAt: string
  inspectionDeadline: string
}

// ---------- Admin ----------

export interface PayoutQueueItem {
  orderId: string
  payoutKobo: number
  sellerFeeKobo: number
  bankName: string | null
  accountNumber: string | null
  accountName: string | null
  releasableAt: string
}

/** No amount field: the payout always comes from the order. */
export interface MarkPaidRequest {
  transferReference: string
}

export interface MarkPaidResponse {
  orderId: string
  state: OrderState
  payoutKobo: number
  sellerFeeKobo: number
  transferReference: string
  paidOutAt: string
}

export interface DisputeView {
  id: string
  orderId: string
  reason: string
  note: string | null
  photoUrls: string[]
  status: DisputeStatus
  refundTransferReference: string | null
  createdAt: string
  resolvedAt: string | null
}

export interface ResolveDisputeRequest {
  decision: 'REFUND' | 'RELEASE'
  /** Required for REFUND only. */
  refundTransferReference?: string | null
}

// ---------- Errors ----------

export type ErrorCode =
  | 'VALIDATION_ERROR'
  | 'ORDER_LIMIT_EXCEEDED'
  | 'PRODUCT_NOT_FOUND'
  | 'INVALID_FEE_CONFIGURATION'
  | 'INVALID_TRANSITION'
  | 'CONFLICT'
  | 'FORBIDDEN'
  | 'UNAUTHORIZED'
  | 'NOT_FOUND'
  | 'ORDER_EXPIRED'
  | 'PAYMENT_INITIATION_UNAVAILABLE'
  | 'PAYMENT_VERIFICATION_UNAVAILABLE'
  | 'PAYMENT_NOT_CONFIRMED'
  | 'PAYMENT_REFERENCE_IN_USE'
  | 'PIN_INCORRECT'
  | 'ORDER_LOCKED'
  | 'PHOTOS_REQUIRED'
  | 'INSPECTION_WINDOW_CLOSED'
  | 'TRANSFER_REFERENCE_CONFLICT'
  | 'DISPUTE_ALREADY_RESOLVED'
  | 'PRODUCT_LIMIT_EXCEEDED'
  | 'RATE_LIMITED'
  | 'INTERNAL_ERROR'

/** The one error body shape. */
export interface ErrorResponse {
  code: ErrorCode
  message: string
}
