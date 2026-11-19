package com.kiosq.audit.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Append-only audit record. Rows are written only by {@code AuditEntryRepository}. */
@Entity
@Immutable
@Table(name = "audit_entries")
public class AuditEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", updatable = false)
    private UUID orderId;

    @Column(name = "action", nullable = false, updatable = false, length = 40)
    private String action;

    @Column(name = "actor_type", nullable = false, updatable = false, length = 10)
    private String actorType;

    @Column(name = "actor_id", updatable = false, length = 64)
    private String actorId;

    @Column(name = "admin_id", updatable = false)
    private UUID adminId;

    @Column(name = "from_state", updatable = false, length = 12)
    private String fromState;

    @Column(name = "to_state", updatable = false, length = 12)
    private String toState;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "details", updatable = false, columnDefinition = "jsonb")
    private String details;

    @Column(name = "dedupe_key", updatable = false, length = 120)
    private String dedupeKey;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    protected AuditEntry() {
    }

    public Long getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public String getAction() { return action; }
    public String getActorType() { return actorType; }
    public String getActorId() { return actorId; }
    public UUID getAdminId() { return adminId; }
    public String getFromState() { return fromState; }
    public String getToState() { return toState; }
    public String getDetails() { return details; }
    public String getDedupeKey() { return dedupeKey; }
    public Instant getCreatedAt() { return createdAt; }
}
