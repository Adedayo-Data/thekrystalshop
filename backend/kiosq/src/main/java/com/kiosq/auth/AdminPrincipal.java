package com.kiosq.auth;

import java.util.UUID;

/** Authenticated admin. The id is an existing admins.id. */
public record AdminPrincipal(UUID id) {
}
