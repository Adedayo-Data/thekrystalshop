package com.kiosq.order.entity;

import com.kiosq.order.service.OrderStateMachine.Permit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An order. The state can only be changed through {@link #changeState(OrderState, Permit)}, which needs a
 * {@link Permit} that only the order state machine can create. The encrypted PIN has no public setter.
 */
@Entity
@Table(name = "orders")
public class Order {

    public static final int MAX_PIN_ATTEMPTS = 5;

    @Id
    private UUID id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 12)
    private OrderState state;

    @Column(name = "item_price_kobo", nullable = false, updatable = false)
    private long itemPriceKobo;

    @Column(name = "buyer_fee_kobo", nullable = false, updatable = false)
    private long buyerFeeKobo;

    @Column(name = "seller_fee_kobo", nullable = false, updatable = false)
    private long sellerFeeKobo;

    @Column(name = "total_kobo", nullable = false, updatable = false)
    private long totalKobo;

    @Column(name = "buyer_name", nullable = false, length = 100)
    private String buyerName;

    @Column(name = "buyer_phone", nullable = false, length = 20)
    private String buyerPhone;

    @Column(name = "delivery_address", nullable = false, length = 300)
    private String deliveryAddress;

    @Column(name = "access_token_hash", nullable = false, length = 64, columnDefinition = "char(64)")
    private String accessTokenHash;

    @Column(name = "payment_reference", length = 100)
    private String paymentReference;

    @Column(name = "checkout_link", length = 2048)
    private String checkoutLink;

    @Column(name = "pin_ciphertext")
    private byte[] pinCiphertext;

    @Column(name = "pin_iv")
    private byte[] pinIv;

    @Column(name = "pin_tag")
    private byte[] pinTag;

    @Column(name = "failed_pin_attempts", nullable = false)
    private int failedPinAttempts;

    @Column(name = "pin_locked", nullable = false)
    private boolean pinLocked;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_method", length = 15)
    private DeliveryMethod deliveryMethod;

    @Column(name = "packed_photo_url", length = 2048)
    private String packedPhotoUrl;

    @Column(name = "confirm_request_count", nullable = false)
    private int confirmRequestCount;

    @Column(name = "last_confirm_request_at")
    private Instant lastConfirmRequestAt;

    @Column(name = "payout_reference", length = 100)
    private String payoutReference;

    @Column(name = "paid_out_by")
    private UUID paidOutBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "dispatched_at")
    private Instant dispatchedAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "inspection_deadline")
    private Instant inspectionDeadline;

    @Column(name = "releasable_at")
    private Instant releasableAt;

    @Column(name = "paid_out_at")
    private Instant paidOutAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Order() {
    }

    /** Creates a new order in state CREATED. Money values are the server-computed snapshot. */
    public Order(UUID id, UUID productId, UUID sellerId,
                 long itemPriceKobo, long buyerFeeKobo, long sellerFeeKobo, long totalKobo,
                 String buyerName, String buyerPhone, String deliveryAddress,
                 String accessTokenHash, Instant createdAt, Instant expiresAt) {
        this.id = id;
        this.productId = productId;
        this.sellerId = sellerId;
        this.state = OrderState.CREATED;
        this.itemPriceKobo = itemPriceKobo;
        this.buyerFeeKobo = buyerFeeKobo;
        this.sellerFeeKobo = sellerFeeKobo;
        this.totalKobo = totalKobo;
        this.buyerName = buyerName;
        this.buyerPhone = buyerPhone;
        this.deliveryAddress = deliveryAddress;
        this.accessTokenHash = accessTokenHash;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    /** The only way to change the state. The permit proves the call comes from the state machine. */
    public void changeState(OrderState target, Permit permit) {
        Objects.requireNonNull(permit, "permit");
        Objects.requireNonNull(target, "target");
        this.state = target;
    }

    /** Replaces the buyer token hash (token recovery). Does not touch state, ledger or PIN. */
    public void replaceAccessTokenHash(String newHash) {
        if (newHash == null || !newHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid token hash");
        }
        this.accessTokenHash = newHash;
    }

    /** Stores the encrypted PIN once, at payment confirmation. */
    public void storeEncryptedPin(byte[] ciphertext, byte[] iv, byte[] tag) {
        if (this.pinCiphertext != null) {
            throw new IllegalStateException("PIN already set");
        }
        this.pinCiphertext = Objects.requireNonNull(ciphertext).clone();
        this.pinIv = Objects.requireNonNull(iv).clone();
        this.pinTag = Objects.requireNonNull(tag).clone();
    }

    /** Admin unlock: clears the attempt count and lock flag and replaces the PIN, which invalidates the old one. */
    public void resetPinLockWithNewPin(byte[] ciphertext, byte[] iv, byte[] tag) {
        this.pinCiphertext = Objects.requireNonNull(ciphertext).clone();
        this.pinIv = Objects.requireNonNull(iv).clone();
        this.pinTag = Objects.requireNonNull(tag).clone();
        this.failedPinAttempts = 0;
        this.pinLocked = false;
    }

    /** Counts a wrong PIN attempt and locks the order at the fifth. Returns the new count. */
    public int registerFailedPinAttempt() {
        if (failedPinAttempts < MAX_PIN_ATTEMPTS) {
            failedPinAttempts++;
        }
        if (failedPinAttempts >= MAX_PIN_ATTEMPTS) {
            pinLocked = true;
        }
        return failedPinAttempts;
    }

    /** Clears the wrong-attempt count after the correct PIN was entered. Does not touch the lock flag. */
    public void resetFailedPinAttempts() {
        this.failedPinAttempts = 0;
    }

    // PIN ciphertext getters return copies; the plaintext PIN is never held here.
    public byte[] getPinCiphertext() { return pinCiphertext == null ? null : pinCiphertext.clone(); }
    public byte[] getPinIv() { return pinIv == null ? null : pinIv.clone(); }
    public byte[] getPinTag() { return pinTag == null ? null : pinTag.clone(); }
    public boolean hasPin() { return pinCiphertext != null; }
    public int getFailedPinAttempts() { return failedPinAttempts; }
    public boolean isPinLocked() { return pinLocked; }

    public UUID getId() { return id; }
    public UUID getProductId() { return productId; }
    public UUID getSellerId() { return sellerId; }
    public OrderState getState() { return state; }
    public long getItemPriceKobo() { return itemPriceKobo; }
    public long getBuyerFeeKobo() { return buyerFeeKobo; }
    public long getSellerFeeKobo() { return sellerFeeKobo; }
    public long getTotalKobo() { return totalKobo; }
    public String getBuyerName() { return buyerName; }
    public String getBuyerPhone() { return buyerPhone; }
    public String getDeliveryAddress() { return deliveryAddress; }
    public String getAccessTokenHash() { return accessTokenHash; }
    public String getPaymentReference() { return paymentReference; }
    public void setPaymentReference(String paymentReference) { this.paymentReference = paymentReference; }
    public String getCheckoutLink() { return checkoutLink; }
    public void setCheckoutLink(String checkoutLink) { this.checkoutLink = checkoutLink; }
    public DeliveryMethod getDeliveryMethod() { return deliveryMethod; }
    public void setDeliveryMethod(DeliveryMethod deliveryMethod) { this.deliveryMethod = deliveryMethod; }
    public String getPackedPhotoUrl() { return packedPhotoUrl; }
    public void setPackedPhotoUrl(String packedPhotoUrl) { this.packedPhotoUrl = packedPhotoUrl; }
    public int getConfirmRequestCount() { return confirmRequestCount; }
    public void setConfirmRequestCount(int confirmRequestCount) { this.confirmRequestCount = confirmRequestCount; }
    public Instant getLastConfirmRequestAt() { return lastConfirmRequestAt; }
    public void setLastConfirmRequestAt(Instant at) { this.lastConfirmRequestAt = at; }
    public String getPayoutReference() { return payoutReference; }
    public void setPayoutReference(String payoutReference) { this.payoutReference = payoutReference; }
    public UUID getPaidOutBy() { return paidOutBy; }
    public void setPaidOutBy(UUID paidOutBy) { this.paidOutBy = paidOutBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
    public Instant getDispatchedAt() { return dispatchedAt; }
    public void setDispatchedAt(Instant at) { this.dispatchedAt = at; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public void setDeliveredAt(Instant at) { this.deliveredAt = at; }
    public Instant getInspectionDeadline() { return inspectionDeadline; }
    public void setInspectionDeadline(Instant at) { this.inspectionDeadline = at; }
    public Instant getReleasableAt() { return releasableAt; }
    public void setReleasableAt(Instant at) { this.releasableAt = at; }
    public Instant getPaidOutAt() { return paidOutAt; }
    public void setPaidOutAt(Instant at) { this.paidOutAt = at; }
    public Long getVersion() { return version; }
}
