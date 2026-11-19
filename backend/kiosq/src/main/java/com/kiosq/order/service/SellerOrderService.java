package com.kiosq.order.service;

import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.DispatchRequest;
import com.kiosq.order.dto.DispatchResponse;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SellerOrderService {

    static final int MAX_PHOTO_URL_LENGTH = 2048;

    private final OrderRepository orders;
    private final OrderStateMachine stateMachine;

    public SellerOrderService(OrderRepository orders, OrderStateMachine stateMachine) {
        this.orders = orders;
        this.stateMachine = stateMachine;
    }

    /** Moves a PAID order owned by the seller to DISPATCHED. */
    @Transactional
    public DispatchResponse dispatch(SellerPrincipal seller, UUID orderId, DispatchRequest request) {
        DeliveryMethod method = parseMethod(request);
        String photoUrl = parsePhotoUrl(request);

        Order order = orders.findByIdForUpdate(orderId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (!order.getSellerId().equals(seller.id())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (order.getState() != OrderState.PAID) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }
        order.setDeliveryMethod(method);
        order.setPackedPhotoUrl(photoUrl);
        Map<String, Object> details = new HashMap<>();
        details.put("deliveryMethod", method.name());
        details.put("packedPhoto", photoUrl != null);
        stateMachine.transition(order, OrderState.DISPATCHED, Actor.seller(seller.id()),
                TransitionDetails.of(details));
        orders.save(order);
        return new DispatchResponse(order.getId(), order.getState().name(), method.name(), order.getDispatchedAt());
    }

    private static DeliveryMethod parseMethod(DispatchRequest request) {
        String raw = request == null ? null : request.deliveryMethod();
        if (raw == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "deliveryMethod is required.");
        }
        try {
            return DeliveryMethod.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "deliveryMethod must be SELLER, TRUSTED_PERSON or COURIER.");
        }
    }

    private static String parsePhotoUrl(DispatchRequest request) {
        String url = request.packedPhotoUrl();
        if (url == null || url.isBlank()) {
            return null;
        }
        if (url.length() > MAX_PHOTO_URL_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "packedPhotoUrl must be at most 2048 characters.");
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || scheme == null
                    || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "packedPhotoUrl must be a valid web link.");
            }
        } catch (java.net.URISyntaxException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "packedPhotoUrl must be a valid web link.");
        }
        return url;
    }
}
