package com.kiosq.product.service;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.product.dto.SellerProductView;
import com.kiosq.product.dto.ValidatedProduct;
import com.kiosq.product.entity.Product;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.seller.repository.SellerRepository;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Property 13 of 02-mvp-auth-catalog: sellers cannot see or change each other's products.
 * Real service and validator over an in-memory repository (no database).
 * <p>
 * <b>Validates: Requirements 5.8, 8.3, 8.5, 14.3</b>
 */
class SellerIsolationPropertyTest {

    private static final String CLOUD = "kiosq-test";
    private static final String URL = "https://res.cloudinary.com/" + CLOUD + "/image/upload/v1/a.jpg";
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final JsonNodeFactory F = JsonNodeFactory.instance;

    private final ProductInputValidator validator =
            new ProductInputValidator(5_000_000L, new CloudinaryImageUrlValidator(CLOUD));

    @Provide
    Arbitrary<String> malformedIds() {
        return Arbitraries.oneOf(
                Arbitraries.strings().alpha().numeric().withChars('-', ' ', '/').ofMaxLength(40)
                        .filter(s -> !isUuid(s)),
                Arbitraries.just(""), Arbitraries.just("null"), Arbitraries.just("not-a-uuid"),
                Arbitraries.just("123"));
    }

    private static boolean isUuid(String s) {
        try {
            UUID.fromString(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static List<Product> seed(UUID seller, int n, long priceBase) {
        List<Product> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new Product(UUID.randomUUID(), seller, "P" + i, "d", URL, priceBase + i, priceBase + i,
                    NOW.plusSeconds(i)));
        }
        return out;
    }

    private SellerProductService service(List<Product> store) {
        ProductRepository products = mock(ProductRepository.class);
        when(products.findByIdAndSellerId(any(), any())).thenAnswer(a -> {
            UUID id = a.getArgument(0);
            UUID seller = a.getArgument(1);
            return store.stream().filter(p -> p.getId().equals(id) && p.getSellerId().equals(seller)).findFirst();
        });
        when(products.findBySellerIdOrderByCreatedAtDescIdDesc(any())).thenAnswer(a -> {
            UUID seller = a.getArgument(0);
            return store.stream().filter(p -> p.getSellerId().equals(seller)).toList();
        });
        when(products.saveAndFlush(any(Product.class))).thenAnswer(a -> a.getArgument(0));
        SellerRepository sellers = mock(SellerRepository.class);
        return new SellerProductService(products, sellers, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private ValidatedProduct update(long asking, UUID bodyId, UUID bodySeller) {
        ObjectNode n = F.objectNode();
        n.put("name", "Hacked");
        n.put("imageUrl", URL);
        n.put("askingPriceKobo", asking);
        n.put("active", false);
        n.put("id", bodyId.toString());
        n.put("sellerId", bodySeller.toString());
        return validator.validate(n, "", true);
    }

    @Property(tries = 200)
    void otherSellersProductLooksLikeNonexistentAndMalformed(
            @ForAll("malformedIds") String malformed, @ForAll int aCount, @ForAll int bCount,
            @ForAll long price) {
        int na = 1 + Math.floorMod(aCount, 5);
        int nb = Math.floorMod(bCount, 5);
        long base = 1 + Math.floorMod(price, 1_000_000L);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        List<Product> store = new ArrayList<>(seed(a, na, base));
        store.addAll(seed(b, nb, base));
        List<Product> aOriginals = store.stream().filter(p -> p.getSellerId().equals(a)).toList();
        List<String> snapshot = aOriginals.stream().map(SellerIsolationPropertyTest::snap).toList();
        SellerProductService svc = service(store);

        ValidatedProduct v = update(base, aOriginals.get(0).getId(), a);
        UUID target = aOriginals.get(0).getId();

        ApiException other = catchThrowableOfType(ApiException.class,
                () -> svc.update(b, target.toString(), v));
        ApiException missing = catchThrowableOfType(ApiException.class,
                () -> svc.update(b, UUID.randomUUID().toString(), v));
        ApiException bad = catchThrowableOfType(ApiException.class, () -> svc.update(b, malformed, v));

        assertThat(other).isNotNull();
        assertThat(other.getCode()).isEqualTo(ErrorCode.NOT_FOUND);
        for (ApiException e : List.of(missing, bad)) {
            assertThat(e).isNotNull();
            assertThat(e.getCode()).isEqualTo(other.getCode());
            assertThat(e.httpStatus()).isEqualTo(other.httpStatus());
            assertThat(e.getMessage()).isEqualTo(other.getMessage());
        }

        // A's products are untouched, and B's list never contains A's products.
        assertThat(aOriginals.stream().map(SellerIsolationPropertyTest::snap).toList()).isEqualTo(snapshot);
        List<SellerProductView> bList = svc.list(b);
        assertThat(bList).hasSize(nb);
        assertThat(bList).noneMatch(view -> aOriginals.stream().anyMatch(p -> p.getId().equals(view.id())));
    }

    @Property(tries = 200)
    void bodySellerIdIsIgnoredWhenUpdatingOwnProduct(@ForAll int count, @ForAll long price) {
        int n = 1 + Math.floorMod(count, 5);
        long base = 1 + Math.floorMod(price, 1_000_000L);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        List<Product> store = new ArrayList<>(seed(b, n, base));
        Product own = store.get(0);
        SellerProductService svc = service(store);

        SellerProductView out = svc.update(b, own.getId().toString(), update(base, UUID.randomUUID(), a));

        assertThat(own.getSellerId()).isEqualTo(b);
        assertThat(out.id()).isEqualTo(own.getId());
        assertThat(svc.list(a)).isEmpty();
        assertThat(svc.list(b)).hasSize(n);
    }

    private static String snap(Product p) {
        return p.getId() + "|" + p.getSellerId() + "|" + p.getName() + "|" + p.getAskingPriceKobo() + "|"
                + p.getFloorPriceKobo() + "|" + p.isActive() + "|" + p.getImageUrl();
    }
}
