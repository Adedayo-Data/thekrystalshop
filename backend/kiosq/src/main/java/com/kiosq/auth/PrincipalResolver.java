package com.kiosq.auth;

import com.kiosq.auth.repository.AdminRepository;
import com.kiosq.seller.repository.SellerRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Maps a role claim to exactly one table. SELLER looks in sellers only, ADMIN in admins only.
 * There is no fallback to the other table.
 */
@Component
public class PrincipalResolver {

    private final SellerRepository sellers;
    private final AdminRepository admins;

    public PrincipalResolver(SellerRepository sellers, AdminRepository admins) {
        this.sellers = sellers;
        this.admins = admins;
    }

    /** Returns the principal, or empty when the role is unknown or the row does not exist. */
    public Optional<Object> resolve(String role, UUID subject) {
        if (role == null || subject == null) {
            return Optional.empty();
        }
        return switch (role) {
            case "SELLER" -> sellers.findById(subject).map(s -> new SellerPrincipal(s.getId()));
            case "ADMIN" -> admins.findById(subject).map(a -> new AdminPrincipal(a.getId()));
            default -> Optional.empty();
        };
    }
}
