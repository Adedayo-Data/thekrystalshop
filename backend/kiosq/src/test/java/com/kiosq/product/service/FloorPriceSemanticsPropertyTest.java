package com.kiosq.product.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.product.dto.SellerProductView;
import com.kiosq.product.dto.ValidatedProduct;
import com.kiosq.product.entity.Product;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Property 10 of 02-mvp-auth-catalog: floor price default and update semantics.
 * Uses the real validator and service with in-memory repository stubs (no database).
 * <p>
 * <b>Validates: Requirements 6.5, 6.8, 8.2</b>
 */
class FloorPriceSemanticsPropertyTest {

    private static final long MAX = 5_000_000L;
    private static final String CLOUD = "kiosq-test";
    private static final String URL = "https://res.cloudinary.com/" + CLOUD + "/image/upload/v1/a.jpg";
    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private final ProductInputValidator validator =
            new ProductInputValidator(MAX, new CloudinaryImageUrlValidator(CLOUD));

    enum FloorKind { ABSENT, NULL, SUPPLIED }

    enum ActiveKind { ABSENT, TRUE, FALSE }

    /** asking, floor kind, floor value (used only when SUPPLIED, always within 1..asking). */
    record Input(long asking, FloorKind kind, long floor) {}

    @Provide
    Arbitrary<Input> inputs() {
        return Combinators.combine(Arbitraries.longs().between(1, MAX),
                Arbitraries.of(FloorKind.class), Arbitraries.longs().between(1, MAX))
                .as((asking, kind, f) -> new Input(asking, kind, 1 + (f - 1) % asking));
    }

    private static ObjectNode body(Input in, ActiveKind active, UUID bodyId, UUID bodySeller) {
        ObjectNode n = F.objectNode();
        n.put("name", "Shoe");
        n.put("imageUrl", URL);
        n.put("askingPriceKobo", in.asking());
        switch (in.kind()) {
            case NULL -> n.putNull("floorPriceKobo");
            case SUPPLIED -> n.put("floorPriceKobo", in.floor());
            default -> { }
        }
        switch (active) {
            case TRUE -> n.put("active", true);
            case FALSE -> n.put("active", false);
            default -> { }
        }
        if (bodyId != null) {
            n.put("id", bodyId.toString());
            n.put("sellerId", bodySeller.toString());
            n.put("createdAt", "1999-01-01T00:00:00Z");
        }
        return n;
    }

    private static long expectedFloor(Input in) {
        return in.kind() == FloorKind.SUPPLIED ? in.floor() : in.asking();
    }

    private SellerProductService service(ProductRepository products) {
        SellerRepository sellers = mock(SellerRepository.class);
        when(sellers.findByIdForUpdate(any())).thenReturn(Optional.of(mock(Seller.class)));
        return new SellerProductService(products, sellers, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Property(tries = 200)
    void floorDefaultsToAskingOnValidateAndCreate(@ForAll("inputs") Input in) {
        ValidatedProduct v = validator.validate(body(in, ActiveKind.ABSENT, null, null), "", false);
        assertThat(v.floorPriceKobo()).isEqualTo(expectedFloor(in));

        ProductRepository products = mock(ProductRepository.class);
        when(products.saveAll(any())).thenAnswer(a -> a.getArgument(0));
        UUID seller = UUID.randomUUID();
        List<SellerProductView> out = service(products).createAll(seller, List.of(v));
        assertThat(out).hasSize(1);
        assertThat(out.get(0).floorPriceKobo()).isEqualTo(expectedFloor(in));
        assertThat(out.get(0).askingPriceKobo()).isEqualTo(in.asking());
    }

    @Property(tries = 200)
    void updateKeepsOrSetsActiveAndIgnoresIdentityFields(
            @ForAll("inputs") Input in, @ForAll ActiveKind active, @ForAll boolean storedActive,
            @ForAll boolean identityInBody) {
        UUID id = UUID.randomUUID();
        UUID seller = UUID.randomUUID();
        Instant created = Instant.parse("2025-05-05T05:05:05Z");
        Product stored = new Product(id, seller, "Old", "old", URL, 999L, 500L, created);
        stored.setActive(storedActive);

        ProductRepository products = mock(ProductRepository.class);
        when(products.findByIdAndSellerId(id, seller)).thenReturn(Optional.of(stored));
        when(products.saveAndFlush(any(Product.class))).thenAnswer(a -> a.getArgument(0));

        ObjectNode json = body(in, active, identityInBody ? UUID.randomUUID() : null,
                UUID.randomUUID());
        ValidatedProduct v = validator.validate(json, "", true);
        SellerProductView out = service(products).update(seller, id.toString(), v);

        boolean expectedActive = switch (active) {
            case ABSENT -> storedActive;
            case TRUE -> true;
            case FALSE -> false;
        };
        assertThat(out.active()).isEqualTo(expectedActive);
        assertThat(out.floorPriceKobo()).isEqualTo(expectedFloor(in));
        assertThat(out.id()).isEqualTo(id);
        assertThat(out.createdAt()).isEqualTo(created);
        assertThat(stored.getSellerId()).isEqualTo(seller);
    }
}
