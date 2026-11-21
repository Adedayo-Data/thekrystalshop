package com.kiosq.product.repository;

import com.kiosq.product.dto.PublicProductView;
import com.kiosq.product.entity.Product;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, UUID> {
    Optional<Product> findByIdAndActiveTrue(UUID id);

    @Query("""
            select new com.kiosq.product.dto.PublicProductView(p.id, p.name, p.description, p.imageUrl,
                   p.askingPriceKobo, s.storeName)
            from Product p, Seller s
            where p.id = :id and p.active = true and s.id = p.sellerId
            """)
    Optional<PublicProductView> findPublicById(@Param("id") UUID id);

    long countBySellerId(UUID sellerId);

    Optional<Product> findByIdAndSellerId(UUID id, UUID sellerId);

    List<Product> findBySellerIdOrderByCreatedAtDescIdDesc(UUID sellerId);

    List<Product> findBySellerIdAndActiveTrueOrderByCreatedAtDescIdDesc(UUID sellerId);
}
