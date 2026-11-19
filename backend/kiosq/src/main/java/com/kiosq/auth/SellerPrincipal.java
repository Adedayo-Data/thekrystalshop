package com.kiosq.auth;

import java.util.UUID;

/** Authenticated seller. The id is an existing sellers.id. */
public record SellerPrincipal(UUID id) {
}
