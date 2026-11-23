package com.kiosq.seller.repository;

import com.kiosq.seller.entity.Seller;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SellerRepository extends JpaRepository<Seller, UUID> {
    Optional<Seller> findByEmail(String email);

    @Query("select s from Seller s where lower(s.email) = :email")
    Optional<Seller> findByEmailLower(@Param("email") String email);

    @Query("select s from Seller s where lower(s.storeSlug) = :slug")
    Optional<Seller> findByStoreSlugLower(@Param("slug") String slug);

    @Modifying
    @Query("update Seller s set s.signupSource = :source where s.id = :id")
    int updateSignupSource(@Param("id") UUID id, @Param("source") String source);

    Optional<Seller> findByWhatsappPhone(String whatsappPhone);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Seller s where s.id = :id")
    Optional<Seller> findByIdForUpdate(@Param("id") UUID id);
}
