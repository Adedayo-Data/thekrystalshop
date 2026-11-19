package com.kiosq.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.order.dto.CreateOrderRequest;
import com.kiosq.order.dto.CreateOrderResponse;
import com.kiosq.order.entity.Order;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.product.entity.Product;
import com.kiosq.product.repository.ProductRepository;
import com.kiosq.support.MutableClock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Combinators;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/** Tests for {@link OrderService#create} using hand-written fakes and Mockito. No database or Docker. */
class OrderServiceCreateTest {

    private static final UUID PRODUCT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SELLER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String GOOD_PHONE = "08031234567";

    private ProductRepository productRepository;
    private OrderRepository orderRepository;
    private AuditService auditService;
    private FeeProperties feeProperties;
    private MutableClock clock;
    private TokenService tokenService;
    private OrderService service;
    /** Stands in for the orders table. */
    private List<Order> savedOrders;

    @BeforeEach
    void setUp() {
        productRepository = mock(ProductRepository.class);
        orderRepository = mock(OrderRepository.class);
        auditService = mock(AuditService.class);
        feeProperties = new FeeProperties();
        clock = new MutableClock();
        tokenService = new TokenService();
        savedOrders = new ArrayList<>();
        when(orderRepository.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            savedOrders.add(o);
            return o;
        });
        service = new OrderService(productRepository, orderRepository, auditService, tokenService,
                feeProperties, clock);
    }

    private void activeProduct(long askingKobo) {
        when(productRepository.findByIdAndActiveTrue(PRODUCT_ID)).thenReturn(
                Optional.of(new Product(PRODUCT_ID, SELLER_ID, "Ankara", "desc", null, askingKobo, 1L)));
    }

    private static CreateOrderRequest request(UUID productId, String name, String phone, String address) {
        return new CreateOrderRequest(productId, name, phone, address);
    }

    private void assertValidationNames(CreateOrderRequest request, String field) {
        assertThatThrownBy(() -> service.create(request))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(e.getMessage()).contains(field);
                });
        assertThat(savedOrders).isEmpty();
        verify(auditService, never()).record(any(Order.class), any(), any(), any(), anyMap());
    }

    @Test
    void invalidBuyerNameGivesValidationErrorNamingField() {
        activeProduct(100_000);
        assertValidationNames(request(PRODUCT_ID, "   ", GOOD_PHONE, "Lagos"), "buyerName");
        assertValidationNames(request(PRODUCT_ID, null, GOOD_PHONE, "Lagos"), "buyerName");
        assertValidationNames(request(PRODUCT_ID, "a".repeat(101), GOOD_PHONE, "Lagos"), "buyerName");
    }

    @Test
    void invalidBuyerPhoneGivesValidationErrorNamingField() {
        activeProduct(100_000);
        assertValidationNames(request(PRODUCT_ID, "Ada", "12345", "Lagos"), "buyerPhone");
        assertValidationNames(request(PRODUCT_ID, "Ada", "", "Lagos"), "buyerPhone");
        assertValidationNames(request(PRODUCT_ID, "Ada", null, "Lagos"), "buyerPhone");
        assertValidationNames(request(PRODUCT_ID, "Ada", "0603123456789", "Lagos"), "buyerPhone");
    }

    @Test
    void invalidDeliveryAddressGivesValidationErrorNamingField() {
        activeProduct(100_000);
        assertValidationNames(request(PRODUCT_ID, "Ada", GOOD_PHONE, " "), "deliveryAddress");
        assertValidationNames(request(PRODUCT_ID, "Ada", GOOD_PHONE, null), "deliveryAddress");
        assertValidationNames(request(PRODUCT_ID, "Ada", GOOD_PHONE, "x".repeat(301)), "deliveryAddress");
    }

    @Test
    void missingProductIdGivesValidationErrorNamingField() {
        assertValidationNames(request(null, "Ada", GOOD_PHONE, "Lagos"), "productId");
    }

    @Test
    void boundaryLengthsAreAccepted() {
        activeProduct(100_000);
        CreateOrderResponse response = service.create(
                request(PRODUCT_ID, "a".repeat(100), "+2348031234567", "x".repeat(300)));
        assertThat(response.orderId()).isNotNull();
        assertThat(savedOrders).hasSize(1);
    }

    @Test
    void overLimitGivesOrderLimitExceededAndWritesNothing() {
        feeProperties.setMaxOrderKobo(5_000_000);
        activeProduct(5_000_001);
        assertThatThrownBy(() -> service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.ORDER_LIMIT_EXCEEDED));
        assertThat(savedOrders).isEmpty();
    }

    @Test
    void orderExactlyAtLimitIsAccepted() {
        feeProperties.setMaxOrderKobo(5_000_000);
        activeProduct(5_000_000);
        assertThat(service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos")).totalKobo())
                .isEqualTo(5_000_000);
    }

    @Test
    void inactiveOrUnknownProductGivesProductNotFound() {
        when(productRepository.findByIdAndActiveTrue(PRODUCT_ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos")))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(ErrorCode.PRODUCT_NOT_FOUND));
        assertThat(savedOrders).isEmpty();
    }

    @Test
    void plainTokenIsReturnedOnceAndOnlyItsHashIsStored() {
        activeProduct(100_000);
        CreateOrderResponse response = service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos"));
        Order stored = savedOrders.get(0);

        assertThat(response.accessToken()).isNotBlank();
        assertThat(stored.getAccessTokenHash())
                .isNotEqualTo(response.accessToken())
                .isEqualTo(tokenService.hash(response.accessToken()))
                .hasSize(64);
        assertThat(tokenService.matches(response.accessToken(), stored.getAccessTokenHash())).isTrue();
        // The token appears nowhere else on the stored order.
        assertThat(stored.getBuyerName() + stored.getBuyerPhone() + stored.getDeliveryAddress())
                .doesNotContain(response.accessToken());
        // The response record is the only place with the plain token; a second order gets a different one.
        CreateOrderResponse second = service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos"));
        assertThat(second.accessToken()).isNotEqualTo(response.accessToken());
    }

    @Test
    void orderIsCreatedWithServerValuesAnd30MinuteExpiry() {
        feeProperties.setBuyerFeeBps(100);
        feeProperties.setSellerFeeBps(200);
        activeProduct(100_000);
        CreateOrderResponse response = service.create(request(PRODUCT_ID, "  Ada  ", "0803-123 4567", "Lagos"));
        Order stored = savedOrders.get(0);

        assertThat(stored.getItemPriceKobo()).isEqualTo(100_000);
        assertThat(stored.getBuyerFeeKobo()).isEqualTo(1_000);
        assertThat(stored.getSellerFeeKobo()).isEqualTo(2_000);
        assertThat(stored.getTotalKobo()).isEqualTo(101_000);
        assertThat(response.totalKobo()).isEqualTo(101_000);
        assertThat(stored.getBuyerName()).isEqualTo("Ada");
        assertThat(stored.getBuyerPhone()).isEqualTo("08031234567");
        assertThat(stored.getSellerId()).isEqualTo(SELLER_ID);
        assertThat(stored.getExpiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
        verify(auditService).record(any(Order.class), any(), any(), any(), anyMap());
    }

    @Test
    void auditRowRollsBackWithTheOrderWhenAuditFails() {
        activeProduct(100_000);
        org.mockito.Mockito.doThrow(new IllegalStateException("injected audit fault"))
                .when(auditService).record(any(Order.class), any(), any(), any(), anyMap());

        // create() must be transactional with default rollback rules, so a runtime fault undoes the order insert.
        Transactional tx = null;
        try {
            tx = OrderService.class.getMethod("create", CreateOrderRequest.class).getAnnotation(Transactional.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
        assertThat(tx).isNotNull();
        assertThat(tx.rollbackFor()).isEmpty();
        assertThat(tx.noRollbackFor()).isEmpty();
        assertThat(tx.readOnly()).isFalse();

        // Simulated transaction: the audit write happens after the order write, in the same call, so the fault
        // escapes create() and the surrounding transaction discards the order.
        List<Order> committed = new ArrayList<>();
        try {
            service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos"));
            committed.addAll(savedOrders);
        } catch (RuntimeException e) {
            savedOrders.clear(); // rollback
            assertThat(e).hasMessage("injected audit fault");
        }
        assertThat(committed).isEmpty();
        assertThat(savedOrders).isEmpty();
    }

    // Feature: order-lifecycle-escrow, Property 4: Fee and price snapshots do not change
    // Validates: Requirements 1.8, 14.7, 14.8, 2.1, 2.4, 2.5, 2.6, 2.7, 2.8
    @Property(tries = 500)
    void feeAndPriceSnapshotsDoNotChange(
            @ForAll("prices") long price,
            @ForAll("bps") int buyerBps,
            @ForAll("bps") int sellerBps,
            @ForAll("minFee") long minFee,
            @ForAll("prices") long newPrice,
            @ForAll("bps") int newBuyerBps,
            @ForAll("bps") int newSellerBps,
            @ForAll("minFee") long newMinFee) {
        setUp();
        feeProperties.setMaxOrderKobo(5_000_000);
        feeProperties.setBuyerFeeBps(buyerBps);
        feeProperties.setSellerFeeBps(sellerBps);
        feeProperties.setMinFeeKobo(minFee);
        Product product = new Product(PRODUCT_ID, SELLER_ID, "Ankara", "desc", null, price, 1L);
        when(productRepository.findByIdAndActiveTrue(PRODUCT_ID)).thenReturn(Optional.of(product));

        Fees expected = FeeCalculator.calculate(price, new FeeConfig(buyerBps, sellerBps, minFee));
        CreateOrderResponse response = service.create(request(PRODUCT_ID, "Ada", GOOD_PHONE, "Lagos"));
        Order stored = savedOrders.get(0);

        // Later changes to the product price and to the fee settings...
        product.setAskingPriceKobo(newPrice);
        feeProperties.setBuyerFeeBps(newBuyerBps);
        feeProperties.setSellerFeeBps(newSellerBps);
        feeProperties.setMinFeeKobo(newMinFee);
        clock.advance(Duration.ofDays(3));

        // ...do not touch the stored snapshot.
        assertThat(stored.getItemPriceKobo()).isEqualTo(expected.itemPrice()).isEqualTo(price);
        assertThat(stored.getBuyerFeeKobo()).isEqualTo(expected.buyerFee());
        assertThat(stored.getSellerFeeKobo()).isEqualTo(expected.sellerFee());
        assertThat(stored.getTotalKobo()).isEqualTo(expected.total());
        assertThat(response.totalKobo()).isEqualTo(expected.total());
        assertThat(stored.getTotalKobo()).isEqualTo(stored.getItemPriceKobo() + stored.getBuyerFeeKobo());
    }

    @Provide
    Arbitrary<Long> prices() {
        return Arbitraries.longs().between(100_000, 5_000_000);
    }

    @Provide
    Arbitrary<Integer> bps() {
        return Arbitraries.integers().between(0, 10_000).edgeCases(c -> c.add(0).add(10_000));
    }

    @Provide
    Arbitrary<Long> minFee() {
        return Combinators.combine(Arbitraries.longs().between(0, 50_000), Arbitraries.of(true, false))
                .as((v, zero) -> zero ? 0L : v);
    }
}
