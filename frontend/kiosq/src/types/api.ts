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

export interface RegisterRequest {
  fullName: string
  storeName: string
  email: string
  whatsappPhone: string
  password: string
  /** Short tag from a ?ref= link. Optional. */
  ref?: string
}

/** identifier is an email or a phone number. */
export interface LoginRequest {
  identifier: string
  password: string
}

export interface AdminLoginRequest {
  email: string
  password: string
}

export interface SellerProfile {
  id: string
  email: string
  fullName: string
  storeName: string
  /** Null for a seller who signed up with Google and has not added a number yet. */
  whatsappPhone: string | null
  /** Readable store link name, for example hydraglow-essentials. */
  storeSlug: string | null
  bankName: string | null
  accountNumber: string | null
  accountName: string | null
  createdAt: string
}

export interface SellerAuthResponse {
  /** Short-lived access token. Keep it in memory only. */
  token: string
  /** When the access token stops working (ISO-8601 UTC). */
  expiresAt: string | null
  profile: SellerProfile
}

/** POST /api/v1/auth/otp/request and /auth/otp/verify bodies. */
export interface OtpRequestBody {
  email: string
}

export interface OtpVerifyBody {
  email: string
  code: string
  ref?: string
}

/** POST /api/v1/auth/step-up/verify. Send stepUpToken as the X-Step-Up-Token header. */
export interface StepUpResponse {
  stepUpToken: string
  expiresAt: string
}

export interface AdminProfile {
  id: string
  email: string
}

export interface AdminAuthResponse {
  token: string
  profile: AdminProfile
}

// ---------- Seller profile and products (request bodies) ----------

export interface UpdateProfileRequest {
  fullName: string
  storeName: string
  whatsappPhone: string
  /** Bank fields: send all three or none. */
  bankName?: string
  accountNumber?: string
  accountName?: string
}

/** Product body. With SellerProduct, the only type allowed to carry floorPriceKobo. */
export interface ProductInput {
  name: string
  description: string
  imageUrl: string
  askingPriceKobo: number
  floorPriceKobo?: number
  active?: boolean
}

export interface BatchProductsRequest {
  products: ProductInput[]
}

// ---------- Public ----------

/** What a buyer may see about a product. No floor price, by design. */
export interface PublicProductView {
  id: string
  name: string
  description: string | null
  imageUrl: string
  priceKobo: number
  /** Buyer Protection fee, worked out by the server. */
  buyerFeeKobo: number
  /** What the buyer pays: price plus fee. */
  totalKobo: number
  sellerStoreName?: string
}

/** GET /api/v1/stores/{sellerId}. A seller's public page: active products only, no floor price. */
export interface StorefrontView {
  storeName: string
  storeSlug: string
  products: PublicProductView[]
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
  /**
   * Only while CREATED. NOT_PAID: no payment was started or found. UNKNOWN: the payment could not be confirmed
   * either way, so the buyer may have paid.
   */
  paymentCheck?: 'NOT_PAID' | 'UNKNOWN'
}

export type DisputeReason = 'NOT_DELIVERED_OR_DELAYED' | 'NOT_AS_DESCRIBED' | 'DAMAGED' | 'OTHER'

export interface InitiatePaymentResponse {
  checkoutLink: string
}

export interface RecoverTokenRequest {
  buyerPhone: string
}

/** Returned once. Store it like any order token, never show or log it. */
export interface RecoverTokenResponse {
  accessToken: string
}

export interface ReportIssueRequest {
  reason: DisputeReason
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
  paidOrderCount: number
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
  productImageUrl?: string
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
  | 'STEP_UP_REQUIRED'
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

// ---------- Admin: link activity ----------

/** GET /api/v1/admin/activity. Distinct anonymous visitors per window. Orders are all-time. */
export interface ActivityRow {
  productId: string
  productName: string
  sellerId: string
  storeName: string
  visitors24h: number
  visitors7d: number
  visitorsAll: number
  buyTaps24h: number
  buyTaps7d: number
  buyTapsAll: number
  ordersCreated: number
  ordersPaid: number
}

/** GET /api/v1/admin/sources. Sellers grouped by the ?ref= tag they signed up with. */
export interface SourceRow {
  source: string
  signups: number
  withProduct: number
  withVisits: number
  withPaidOrder: number
  withCompletedDeal: number
}

// ---------- Admin: seller emails ----------

/** POST /api/v1/admin/campaigns and /campaigns/test. */
export interface CampaignRequest {
  subject: string
  html: string
}

/** GET /api/v1/admin/campaigns. status is SENDING or COMPLETED. */
export interface CampaignView {
  id: string
  subject: string
  status: string
  recipientCount: number
  sentCount: number
  failedCount: number
  pendingCount: number
  createdAt: string
  completedAt?: string
}

/** GET /api/v1/admin/campaigns/audience. */
export interface AudienceView {
  sellerCount: number
}

/** POST /api/v1/admin/campaigns/test. */
export interface TestSendResponse {
  sentTo: string
}
