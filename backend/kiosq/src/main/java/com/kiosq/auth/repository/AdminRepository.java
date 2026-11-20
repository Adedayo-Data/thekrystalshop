package com.kiosq.auth.repository;

import com.kiosq.auth.entity.Admin;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdminRepository extends JpaRepository<Admin, UUID> {
    Optional<Admin> findByEmail(String email);

    @Query("select a from Admin a where lower(a.email) = :email")
    Optional<Admin> findByEmailLower(@Param("email") String email);
}
