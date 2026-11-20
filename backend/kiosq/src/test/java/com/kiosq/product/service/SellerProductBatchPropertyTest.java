package com.kiosq.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.product.controller.SellerProductController;
import com.kiosq.product.dto.SellerProductView;
import com.kiosq.product.dto.ValidatedProduct;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import com.kiosq.support.AbstractPostgresIT;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Feature: 02-mvp-auth-catalog, Property 12: Batch creation is all or nothing and respects the cap.
 *
 * <p>Runs against a real PostgreSQL because the forced-failure case needs a real transaction rollback.
 * 200 tries from a fixed seed.
 *
 * <p><b>Validates: Requirements 7.2, 7.4, 7.5, 7.6, 7.8, 14.2</b>
 */
class SellerProductBatchPropertyTest extends AbstractPostgresIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String URL_PREFIX = "https://res.cloudinary.com/kiosq-test/image/upload/";

    @Autowired SellerProductService service;
    @Autowired ProductRepository products;
    @Autowired SellerRepository sellers;
    @Autowired CloudinaryProperties cloudinary;
    @Autowired FeeProperties fees;

    @Test
    void batchCreationIsAllOrNothingAndRespectsCap() throws Exception {
        SellerProductController controller = new SellerProductController(service, cloudinary, fees);
        Random rnd = new Random(20260612L);

        for (int run = 0; run < 200; run++) {
            truncateAllData();
            UUID sellerId = UUID.randomUUID();
            sellers.saveAndFlush(new Seller(sellerId, "s" + run + "@example.com", "hash", "Seller " + run));
            SellerPrincipal principal = new SellerPrincipal(sellerId);

            int existing = rnd.nextInt(21);
            if (existing > 0) {
                List<ValidatedProduct> seed = new ArrayList<>();
                for (int i = 0; i < existing; i++) {
                    seed.add(valid("seed" + i));
                }
                service.createAll(sellerId, seed);
            }
            assertThat(products.countBySellerId(sellerId)).isEqualTo(existing);

            int n = rnd.nextInt(26);
            boolean forceFailure = rnd.nextInt(4) == 0;
            List<Boolean> invalid = new ArrayList<>();
            ArrayNode arr = JSON.createArrayNode();
            int firstInvalid = -1;
            for (int i = 0; i < n; i++) {
                boolean bad = !forceFailure && rnd.nextInt(6) == 0;
                invalid.add(bad);
                if (bad && firstInvalid < 0) {
                    firstInvalid = i;
                }
                arr.add(item("item" + i, bad ? rnd.nextInt(3) : -1));
            }
            ObjectNode body = JSON.createObjectNode();
            body.set("products", arr);
            String ctx = "run=" + run + " existing=" + existing + " n=" + n + " firstInvalid=" + firstInvalid
                    + " forceFailure=" + forceFailure;

            if (forceFailure && n >= 1 && existing + n <= 20) {
                // A failure while saving item k rolls back the whole batch.
                int k = rnd.nextInt(n);
                List<ValidatedProduct> items = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    items.add(i == k ? new ValidatedProduct(null, "", URL_PREFIX + "x.jpg", 100, 100, null)
                            : valid("item" + i));
                }
                assertThatThrownBy(() -> service.createAll(sellerId, items)).as(ctx).isInstanceOf(Exception.class);
                assertThat(products.countBySellerId(sellerId)).as(ctx).isEqualTo(existing);
                continue;
            }

            if (n < 1 || n > 20) {
                assertCode(() -> controller.batch(principal, body), ErrorCode.VALIDATION_ERROR, null, ctx);
                assertThat(products.countBySellerId(sellerId)).as(ctx).isEqualTo(existing);
            } else if (firstInvalid >= 0) {
                assertCode(() -> controller.batch(principal, body), ErrorCode.VALIDATION_ERROR,
                        "products[" + firstInvalid + "].", ctx);
                assertThat(products.countBySellerId(sellerId)).as(ctx).isEqualTo(existing);
            } else if (existing + n > 20) {
                assertCode(() -> controller.batch(principal, body), ErrorCode.PRODUCT_LIMIT_EXCEEDED, null, ctx);
                assertThat(products.countBySellerId(sellerId)).as(ctx).isEqualTo(existing);
            } else {
                List<SellerProductView> created = controller.batch(principal, body);
                assertThat(created).as(ctx).hasSize(n);
                assertThat(products.countBySellerId(sellerId)).as(ctx).isEqualTo(existing + n);
            }
        }
    }

    private static ValidatedProduct valid(String name) {
        return new ValidatedProduct(name, "", URL_PREFIX + name + ".jpg", 100_000, 100_000, null);
    }

    /** kind -1: valid. 0: missing name. 1: price zero. 2: foreign cloud image URL. */
    private static ObjectNode item(String name, int kind) {
        ObjectNode o = JSON.createObjectNode();
        if (kind != 0) {
            o.put("name", name);
        }
        o.put("imageUrl", kind == 2 ? "https://res.cloudinary.com/other/image/upload/x.jpg"
                : URL_PREFIX + name + ".jpg");
        o.put("askingPriceKobo", kind == 1 ? 0 : 100_000);
        return o;
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code,
                                   String messagePrefix, String ctx) {
        assertThatThrownBy(call).as(ctx).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.getCode()).isEqualTo(code);
            if (messagePrefix != null) {
                assertThat(e.getMessage()).startsWith(messagePrefix);
            }
        });
    }
}
