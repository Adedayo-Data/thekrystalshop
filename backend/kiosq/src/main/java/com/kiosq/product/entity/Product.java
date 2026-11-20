package com.kiosq.product.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A product. The floor price is private to the seller and must never be mapped to a public DTO. */
@Entity
@Table(name = "products")
public class Product {

    @Id
    private UUID id;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private UUID sellerId;

    @Column(name = "name", nullable = false, length = 150)
    private String name;

    @Column(name = "description")
    private String description;

    @Column(name = "image_url", length = 2048)
    private String imageUrl;

    @Column(name = "asking_price_kobo", nullable = false)
    private long askingPriceKobo;

    @Column(name = "floor_price_kobo", nullable = false)
    private long floorPriceKobo;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Product() {
    }

    public Product(UUID id, UUID sellerId, String name, String description, String imageUrl,
                   long askingPriceKobo, long floorPriceKobo) {
        this(id, sellerId, name, description, imageUrl, askingPriceKobo, floorPriceKobo, Instant.now());
    }

    public Product(UUID id, UUID sellerId, String name, String description, String imageUrl,
                   long askingPriceKobo, long floorPriceKobo, Instant createdAt) {
        this.id = id;
        this.sellerId = sellerId;
        this.name = name;
        this.description = description;
        this.imageUrl = imageUrl;
        this.askingPriceKobo = askingPriceKobo;
        this.floorPriceKobo = floorPriceKobo;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    public UUID getId() { return id; }
    public UUID getSellerId() { return sellerId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public long getAskingPriceKobo() { return askingPriceKobo; }
    public void setAskingPriceKobo(long askingPriceKobo) { this.askingPriceKobo = askingPriceKobo; }
    public long getFloorPriceKobo() { return floorPriceKobo; }
    public void setFloorPriceKobo(long floorPriceKobo) { this.floorPriceKobo = floorPriceKobo; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getCreatedAt() { return createdAt; }
}
