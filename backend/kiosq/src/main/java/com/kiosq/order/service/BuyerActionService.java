package com.kiosq.order.service;

import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.dispute.entity.Dispute;
import com.kiosq.dispute.entity.DisputeReason;
import com.kiosq.dispute.repository.DisputeRepository;
import com.kiosq.order.dto.BuyerActionResponse;
import com.kiosq.order.dto.ReportIssueRequest;
import com.kiosq.order.dto.ReturnRulesResponse;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Buyer actions on a DELIVERED order: confirm delivery, or report an issue. Buyer proves identity with the order token. */
@Service
public class BuyerActionService {
    static final int MAX_NOTE_LENGTH = 1000;
    static final int MAX_PHOTOS = 5;
    static final int MAX_URL_LENGTH = 2048;

    static final List<String> RETURN_RULES = List.of(
            "If you send the item back, you pay the transport cost for the return.",
            "The item must come back unbroken and in its original condition.");

    private final OrderRepository orders;
    private final DisputeRepository disputes;
    private final OrderStateMachine stateMachine;
    private final TokenService tokenService;
    private final Clock clock;

    public BuyerActionService(OrderRepository orders, DisputeRepository disputes, OrderStateMachine stateMachine,
                              TokenService tokenService, Clock clock) {
        this.orders = orders;
        this.disputes = disputes;
        this.stateMachine = stateMachine;
        this.tokenService = tokenService;
        this.clock = clock;
    }

    /** Moves a DELIVERED order to RELEASABLE. Allowed until the scheduled release moves it, even after the window ends. */
    @Transactional
    public BuyerActionResponse confirmDelivery(UUID orderId, String token) {
        Order order = lockAndCheckToken(orderId, token);
        if (order.getState() != OrderState.DELIVERED) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }
        stateMachine.transition(order, OrderState.RELEASABLE, Actor.buyer(),
                TransitionDetails.of(Map.of("trigger", "BUYER_CONFIRMED")));
        orders.save(order);
        return new BuyerActionResponse(order.getId(), order.getState().name(), null);
    }

    /** Creates one OPEN dispute and moves the order to DISPUTED. */
    @Transactional
    public BuyerActionResponse reportIssue(UUID orderId, String token, ReportIssueRequest request) {
        Order order = lockAndCheckToken(orderId, token);
        DisputeReason reason = parseReason(request);
        String note = parseNote(request);
        List<String> photos = parsePhotos(request);
        if (reason != DisputeReason.NOT_DELIVERED_OR_DELAYED && photos.isEmpty()) {
            throw new ApiException(ErrorCode.PHOTOS_REQUIRED);
        }
        if (order.getState() != OrderState.DELIVERED) {
            throw new ApiException(ErrorCode.INVALID_TRANSITION);
        }
        Instant now = clock.instant();
        if (order.getInspectionDeadline() == null || now.isAfter(order.getInspectionDeadline())) {
            throw new ApiException(ErrorCode.INSPECTION_WINDOW_CLOSED);
        }
        Dispute dispute = new Dispute(UUID.randomUUID(), order.getId(), reason, note,
                photos.toArray(new String[0]), now);
        disputes.save(dispute);
        Map<String, Object> details = new HashMap<>();
        details.put("disputeId", dispute.getId().toString());
        details.put("reason", reason.name());
        details.put("photoCount", photos.size());
        stateMachine.transition(order, OrderState.DISPUTED, Actor.buyer(), TransitionDetails.of(details));
        orders.save(order);
        return new BuyerActionResponse(order.getId(), order.getState().name(), dispute.getId());
    }

    @Transactional(readOnly = true)
    public ReturnRulesResponse returnRules(UUID orderId, String token) {
        Order order = orderId == null ? null : orders.findById(orderId).orElse(null);
        if (order == null || !tokenService.matches(token, order.getAccessTokenHash())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return new ReturnRulesResponse(RETURN_RULES);
    }

    private Order lockAndCheckToken(UUID orderId, String token) {
        Order order = orderId == null ? null : orders.findByIdForUpdate(orderId).orElse(null);
        if (order == null || !tokenService.matches(token, order.getAccessTokenHash())) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        return order;
    }

    private static DisputeReason parseReason(ReportIssueRequest request) {
        if (request == null || request.reason() == null) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "reason is required.");
        }
        try {
            return DisputeReason.valueOf(request.reason());
        } catch (IllegalArgumentException e) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR,
                    "reason must be NOT_DELIVERED_OR_DELAYED, NOT_AS_DESCRIBED, DAMAGED or OTHER.");
        }
    }

    private static String parseNote(ReportIssueRequest request) {
        String note = request.note();
        if (note != null && note.length() > MAX_NOTE_LENGTH) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "note must be at most 1000 characters.");
        }
        return note == null || note.isBlank() ? null : note;
    }

    private static List<String> parsePhotos(ReportIssueRequest request) {
        List<String> urls = request.photoUrls() == null ? List.of() : request.photoUrls();
        if (urls.size() > MAX_PHOTOS) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "You can add at most 5 photos.");
        }
        for (String url : urls) {
            if (!isValidUrl(url)) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Each photo must be a valid web link.");
            }
        }
        return List.copyOf(urls);
    }

    private static boolean isValidUrl(String url) {
        if (url == null || url.isBlank() || url.length() > MAX_URL_LENGTH) {
            return false;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            return uri.getHost() != null && scheme != null
                    && (scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"));
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
