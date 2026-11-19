package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.kiosq.auth.JwtAuthFilter;
import com.kiosq.auth.SellerPrincipal;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.GlobalExceptionHandler;
import com.kiosq.order.dto.DeliverRequest;
import com.kiosq.order.dto.DispatchRequest;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.service.DeliveryPinService;
import com.kiosq.order.service.OrderViewService;
import com.kiosq.order.service.SellerOrderService;
import com.kiosq.order.service.TokenService;
import com.kiosq.order.service.TransitionDetails;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinEncryptionKeyProvider;
import com.kiosq.security.crypto.PinService;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Logs captured during a flow with in-memory fakes never contain the PIN, order token or keys.
 * No Docker needed.
 * **Validates: Requirements 15.4, 15.5, 15.11**
 */
class SensitiveLogCaptureTest {

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Level previous;

    @BeforeEach
    void attach() {
        previous = root.getLevel();
        root.setLevel(Level.TRACE);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void detach() {
        root.detachAppender(appender);
        root.setLevel(previous);
    }

    private String captured() {
        StringBuilder all = new StringBuilder();
        for (ILoggingEvent e : appender.list) {
            all.append(e.getFormattedMessage()).append('\n');
            if (e.getThrowableProxy() != null) {
                all.append(ThrowableProxyUtil.asString(e.getThrowableProxy())).append('\n');
            }
            if (e.getArgumentArray() != null) {
                for (Object a : e.getArgumentArray()) {
                    all.append(a).append('\n');
                }
            }
        }
        return all.toString();
    }

    @Test
    void fullFlowLogsNoPinTokenOrKey() throws Exception {
        String keyBase64 = Base64.getEncoder().encodeToString(new byte[32]);
        String jwtSecret = "jwt-secret-jwt-secret-jwt-secret-jwt-secret-0000";
        InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        InMemoryOrderRepository orders = new InMemoryOrderRepository();
        PinService pins = new PinService(new PinEncryptionKeyProvider(keyBase64), null, null);
        TokenService tokens = new TokenService();
        SellerOrderService dispatcher = new SellerOrderService(orders.repository, fakes.stateMachine);
        DeliveryPinService delivery = new DeliveryPinService(
                orders.repository, fakes.stateMachine, pins, fakes.auditService);
        UUID orderId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        TokenService.IssuedToken token = tokens.issue();
        Order order = new Order(orderId, UUID.randomUUID(), sellerId, 2_500_000L, 0, 0, 2_500_000L,
                "Ada", "08012345678", "12 Marina Road", token.hash(),
                fakes.clock.instant(), fakes.clock.instant().plusSeconds(1800));
        PinCrypto.Sealed sealed = pins.generateAndEncrypt(orderId);
        order.storeEncryptedPin(sealed.ciphertext(), sealed.iv(), sealed.tag());
        orders.add(order);
        String pin = pins.revealToBuyer(order);

        fakes.stateMachine.transition(order, OrderState.PAID, Actor.webhook(), TransitionDetails.none());
        SellerPrincipal seller = new SellerPrincipal(sellerId);
        dispatcher.dispatch(seller, orderId, new DispatchRequest("COURIER", null));
        String wrong = String.format("%04d", (Integer.parseInt(pin) + 1) % 10_000);
        delivery.deliver(seller, orderId, new DeliverRequest(wrong));
        delivery.deliver(seller, orderId, new DeliverRequest(pin));

        OrderViewService views = new OrderViewService(orders.repository, tokens, null, pins);
        views.view(orderId, token.token());
        try {
            views.view(orderId, "wrong-" + token.token());
        } catch (ApiException expected) {
            // handled below by the exception handler
            new GlobalExceptionHandler().handleApi(expected);
        }
        // unexpected-error path, the one that logs a stack trace
        new GlobalExceptionHandler().handleUnexpected(new IllegalStateException("boom"));

        // Bearer token handling in the JWT filter, with a bad token
        String bearer = "not-a-real.jwt.token-" + UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/seller/products");
        request.addHeader("Authorization", "Bearer " + bearer);
        new JwtAuthFilter(jwtSecret, null)
                .doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        // failing key setup also logs nothing sensitive
        try {
            PinEncryptionKeyProvider.parse("short" + keyBase64.substring(0, 8));
        } catch (IllegalStateException expected) {
            // message only
        }

        assertThat(appender.list).as("the flow should have produced at least one log event").isNotEmpty();
        String logs = captured();
        assertThat(logs).doesNotContain(">" + pin + "<").doesNotContain("pin=" + pin)
                .doesNotContain("PIN " + pin).doesNotContain(wrong);
        assertThat(logs).doesNotContain(token.token()).doesNotContain(token.hash());
        assertThat(logs).doesNotContain(keyBase64).doesNotContain(jwtSecret).doesNotContain(bearer);
    }
}
