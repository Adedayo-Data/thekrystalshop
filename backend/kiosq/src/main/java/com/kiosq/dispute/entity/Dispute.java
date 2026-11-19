package com.kiosq.dispute.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "disputes")
public class Dispute {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false, unique = true)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason", nullable = false, updatable = false, length = 25)
    private DisputeReason reason;

    @Column(name = "note", length = 1000)
    private String note;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "photo_urls", nullable = false, columnDefinition = "text[]")
    private String[] photoUrls = new String[0];

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DisputeStatus status = DisputeStatus.OPEN;

    @Column(name = "refund_transfer_reference", length = 100)
    private String refundTransferReference;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Dispute() {
    }

    public Dispute(UUID id, UUID orderId, DisputeReason reason, String note, String[] photoUrls, Instant createdAt) {
        this.id = id;
        this.orderId = orderId;
        this.reason = reason;
        this.note = note;
        this.photoUrls = photoUrls == null ? new String[0] : photoUrls.clone();
        this.createdAt = createdAt;
    }

    /** Records the admin decision. */
    public void resolve(DisputeStatus resolution, UUID adminId, String refundTransferReference, Instant at) {
        if (resolution == DisputeStatus.OPEN) {
            throw new IllegalArgumentException("Resolution cannot be OPEN");
        }
        this.status = resolution;
        this.resolvedBy = adminId;
        this.refundTransferReference = refundTransferReference;
        this.resolvedAt = at;
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public DisputeReason getReason() { return reason; }
    public String getNote() { return note; }
    public String[] getPhotoUrls() { return photoUrls.clone(); }
    public DisputeStatus getStatus() { return status; }
    public String getRefundTransferReference() { return refundTransferReference; }
    public UUID getResolvedBy() { return resolvedBy; }
    public Instant getResolvedAt() { return resolvedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
