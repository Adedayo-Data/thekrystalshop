package com.kiosq.common;

import java.util.Objects;
import java.util.UUID;

/**
 * Who caused a change. An ADMIN actor always carries the admins.id; SELLER carries the seller id when known;
 * BUYER, SYSTEM and WEBHOOK carry no id.
 */
public record Actor(Type type, UUID id) {

    public enum Type { BUYER, SELLER, ADMIN, SYSTEM, WEBHOOK }

    public Actor {
        Objects.requireNonNull(type, "type");
        if (type == Type.ADMIN && id == null) {
            throw new IllegalArgumentException("An admin actor needs admins.id");
        }
    }

    public static Actor buyer() {
        return new Actor(Type.BUYER, null);
    }

    public static Actor seller(UUID sellerId) {
        return new Actor(Type.SELLER, sellerId);
    }

    public static Actor admin(UUID adminId) {
        return new Actor(Type.ADMIN, Objects.requireNonNull(adminId, "adminId"));
    }

    public static Actor system() {
        return new Actor(Type.SYSTEM, null);
    }

    public static Actor webhook() {
        return new Actor(Type.WEBHOOK, null);
    }
}
