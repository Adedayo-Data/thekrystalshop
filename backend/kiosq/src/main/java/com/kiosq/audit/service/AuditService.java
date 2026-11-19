package com.kiosq.audit.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.audit.repository.AuditEntryRepository;
import com.kiosq.common.Actor;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes append-only audit rows. {@code admin_id} is set only for ADMIN actors. The details map must never hold
 * a PIN, ciphertext, key, token or secret: such keys are rejected before anything is written.
 */
@Service
public class AuditService {

    /** Action name used for rows written by the order state machine. */
    public static final String STATE_CHANGE = "STATE_CHANGE";

    private final AuditEntryRepository repository;
    private final ObjectMapper objectMapper;

    public AuditService(AuditEntryRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /** Records a state change (from may be null for the first row of an order). Joins the caller's transaction. */
    @Transactional
    public void record(Order order, OrderState from, OrderState to, Actor actor, Map<String, ?> details) {
        record(order.getId(), STATE_CHANGE, from, to, actor, details);
    }

    /** Records any action in the caller's transaction, so it commits or rolls back with the caller's work. */
    @Transactional
    public void record(UUID orderId, String action, OrderState from, OrderState to, Actor actor,
                       Map<String, ?> details) {
        repository.insert(orderId, action, actor.type().name(), actorId(actor), adminId(actor),
                name(from), name(to), toJson(details));
    }

    /**
     * Writes the row only if {@code dedupeKey} has not been used. Returns true when a row was written,
     * false when it already existed.
     */
    @Transactional
    public boolean recordOnce(String dedupeKey, UUID orderId, String action, Actor actor, Map<String, ?> details) {
        if (dedupeKey == null || dedupeKey.isBlank()) {
            throw new IllegalArgumentException("dedupeKey is required");
        }
        return repository.insertOnce(orderId, action, actor.type().name(), actorId(actor), adminId(actor),
                null, null, toJson(details), dedupeKey) > 0;
    }

    /**
     * Writes the row in its own transaction, so it survives a rollback of the caller (used for decrypt-failure rows
     * where the order must stay unchanged but the failure must be traceable). Call it from another bean so the
     * Spring proxy applies.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(UUID orderId, String action, Actor actor, Map<String, ?> details) {
        repository.insert(orderId, action, actor.type().name(), actorId(actor), adminId(actor),
                null, null, toJson(details));
    }

    private static String name(OrderState state) {
        return state == null ? null : state.name();
    }

    private static String actorId(Actor actor) {
        return actor.type() == Actor.Type.SELLER && actor.id() != null ? actor.id().toString() : null;
    }

    private static UUID adminId(Actor actor) {
        return actor.type() == Actor.Type.ADMIN ? actor.id() : null;
    }

    private String toJson(Map<String, ?> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        assertNoSecrets(details);
        try {
            return objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Audit details could not be written as JSON", e);
        }
    }

    private static void assertNoSecrets(Object value) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null && isSensitiveKey(e.getKey().toString())) {
                    throw new IllegalArgumentException("Audit details must not contain a sensitive field");
                }
                assertNoSecrets(e.getValue());
            }
        } else if (value instanceof Collection<?> items) {
            items.forEach(AuditService::assertNoSecrets);
        } else if (value instanceof byte[]) {
            throw new IllegalArgumentException("Audit details must not contain binary data");
        }
    }

    static boolean isSensitiveKey(String key) {
        String k = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return k.equals("pin") || k.equals("key") || k.endsWith("pin")
                || k.contains("ciphertext") || k.contains("secret") || k.contains("password")
                || k.contains("authorization") || k.contains("token") || k.contains("encryptionkey")
                || k.contains("apikey") || k.contains("pinkey");
    }
}
