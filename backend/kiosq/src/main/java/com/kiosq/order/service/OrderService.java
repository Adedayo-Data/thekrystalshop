package com.kiosq.order.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.FeeProperties;
import com.kiosq.common.PhoneNormalizer;
import com.kiosq.order.dto.CreateOrderRequest;
import com.kiosq.order.dto.CreateOrderResponse;
import com.kiosq.order.entity.Order;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.product.entity.Product;
import com.kiosq.product.repository.ProductRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderService {

    /** An unpaid order expires this long after creation. */
    public static final Duration UNPAID_LIFETIME = Duration.ofMinutes(30);

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final AuditService auditService;
    private final TokenService tokenService;
    private final FeeProperties feeProperties;
    private final Clock clock;

    public OrderService(ProductRepository productRepository, OrderRepository orderRepository,
                        AuditService auditService, TokenService tokenService,
                        FeeProperties feeProperties, Clock clock) {
        this.productRepository = productRepository;
        this.orderRepository = orderRepository;
        this.auditService = auditService;
        this.tokenService = tokenService;
        this.feeProperties = feeProperties;
        this.clock = clock;
    }

    /** Optional, so unit tests can build this class without it. Tells the release scheduler an order changed. */
    private OrderActivity activity;

    @Autowired(required = false)
    public void setOrderActivity(OrderActivity activity) {
        this.activity = activity;
    }

    @Transactional
    public CreateOrderResponse create(CreateOrderRequest request) {
        String name = request.buyerName() == null ? "" : request.buyerName().trim();
        String address = request.deliveryAddress() == null ? "" : request.deliveryAddress().trim();
        if (name.isEmpty() || name.length() > 100) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "buyerName must be 1 to 100 characters");
        }
        if (address.isEmpty() || address.length() > 300) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "deliveryAddress must be 1 to 300 characters");
        }
        String phone = normalizePhone(request.buyerPhone());
        if (phone == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "buyerPhone must be a Nigerian phone number");
        }
        if (request.productId() == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "productId is required");
        }

        Product product = productRepository.findByIdAndActiveTrue(request.productId())
                .orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND));

        long price = product.getAskingPriceKobo();
        if (price > feeProperties.getMaxOrderKobo()) {
            throw new ApiException(ErrorCode.ORDER_LIMIT_EXCEEDED,
                    "This order is above the maximum order value.");
        }
        Fees fees = FeeCalculator.calculate(price, feeProperties.toFeeConfig());

        TokenService.IssuedToken token = tokenService.issue();
        Instant now = clock.instant();
        Order order = new Order(UUID.randomUUID(), product.getId(), product.getSellerId(),
                fees.itemPrice(), fees.buyerFee(), fees.sellerFee(), fees.total(),
                name, phone, address, token.hash(), now, now.plus(UNPAID_LIFETIME));
        try {
            orderRepository.saveAndFlush(order);
        } catch (DataIntegrityViolationException e) {
            // The only expected violation is the unique Customer_Email_Alias index (17.17).
            log.error("Order insert rejected by a database constraint");
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
        auditService.record(order, null, order.getState(), Actor.buyer(), Map.of("totalKobo", fees.total()));
        if (activity != null) {
            activity.changed();
        }
        return new CreateOrderResponse(order.getId(), token.token(), order.getTotalKobo(), order.getExpiresAt());
    }

    /** Delegates to {@link PhoneNormalizer}. Kept so existing callers and tests do not change. */
    static String normalizePhone(String raw) { return PhoneNormalizer.normalize(raw); }
}
