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
import com.kiosq.auth.service.InitialAdminSeeder;
import com.kiosq.support.AbstractPostgresIT;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Nested;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    /**
     * Register, login (good and bad), token recovery, a 429 and the admin seeder run through the real
     * Spring context and PostgreSQL. Needs Docker. Recovery is limited to one try per order so the second
     * try returns 429.
     * **Validates: Requirements 2.14, 14.11, 16.18, 16.19, 16.20, 16.21, 16.22, 16.23**
     */
    @Nested
    @AutoConfigureMockMvc
    @TestPropertySource(properties = {"kiosq.ratelimit.recover-order.capacity=1"})
    class HttpFlowsLogNoSecrets extends AbstractPostgresIT {

        private static final String PASSWORD = "Zq9!distinctive-Passw0rd";
        private static final String ADMIN_PASSWORD = "Adm1n!distinctive-Seed-Pw";
        private static final String BUYER_PHONE = "08077665544";
        private static final String PIN = "7391";

        @Autowired MockMvc mvc;
        @Autowired JdbcTemplate jdbc;
        @Autowired TransactionTemplate tx;
        @Autowired PasswordEncoder encoder;
        @Autowired TokenService tokenService;
        @Autowired PinEncryptionKeyProvider keyProvider;

        private String json(String path, String body) throws Exception {
            return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andReturn().getResponse().getContentAsString();
        }

        private static String field(String json, String name) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("\"" + name + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
            return m.find() ? m.group(1) : null;
        }

        @Test
        void authRecoveryRateLimitAndSeederLogNoSecrets() throws Exception {
            // Production level for frameworks (their DEBUG logs request bodies and entities by design),
            // full DEBUG for our own code.
            root.setLevel(Level.INFO);
            Logger ours = (Logger) LoggerFactory.getLogger("com.kiosq");
            Level oursBefore = ours.getLevel();
            ours.setLevel(Level.TRACE);
            appender.list.clear();
            String email = "log-check@example.com";
            String body = "{\"fullName\":\"Ada Obi\",\"storeName\":\"Ada Fabrics\",\"email\":\"" + email
                    + "\",\"whatsappPhone\":\"08031112222\",\"password\":\"" + PASSWORD + "\"}";
            String registered = json("/api/v1/auth/register", body);
            String registerJwt = field(registered, "token");
            String loginJwt = field(json("/api/v1/auth/login",
                    "{\"identifier\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"), "token");
            json("/api/v1/auth/login",
                    "{\"identifier\":\"" + email + "\",\"password\":\"Wr0ng!distinctive-Guess\"}");
            String sellerHash = jdbc.queryForObject("SELECT password_hash FROM sellers WHERE email = ?",
                    String.class, email);
            assertThat(registerJwt).isNotBlank();
            assertThat(loginJwt).isNotBlank();

            // bad bearer token on a protected path
            String badBearer = "bad.bearer." + UUID.randomUUID();
            mvc.perform(get("/api/v1/seller/products").header("Authorization", "Bearer " + badBearer));
            mvc.perform(get("/api/v1/seller/products").header("Authorization", "Bearer " + loginJwt));

            // token recovery: first try works, second try hits the per-order limit
            UUID sellerId = UUID.fromString(jdbc.queryForObject(
                    "SELECT id::text FROM sellers WHERE email = ?", String.class, email));
            UUID productId = UUID.randomUUID();
            jdbc.update("INSERT INTO products (id, seller_id, name, asking_price_kobo, floor_price_kobo) "
                    + "VALUES (?, ?, 'Item', 500000, 300000)", productId, sellerId);
            UUID orderId = UUID.randomUUID();
            Instant now = clock.instant();
            String oldToken = "old-order-token-" + UUID.randomUUID();
            PinCrypto.Sealed sealed = PinCrypto.encrypt(keyProvider.getKey(), orderId, PIN);
            jdbc.update("INSERT INTO orders (id, product_id, seller_id, state, item_price_kobo, buyer_fee_kobo, "
                    + "seller_fee_kobo, total_kobo, buyer_name, buyer_phone, delivery_address, access_token_hash, "
                    + "payment_reference, expires_at, paid_at, pin_ciphertext, pin_iv, pin_tag, failed_pin_attempts, "
                    + "pin_locked, delivered_at, inspection_deadline) "
                    + "VALUES (?, ?, ?, 'DELIVERED', 500000, 0, 0, 500000, 'Buyer', ?, 'Lagos', ?, ?, ?, ?, ?, ?, ?, "
                    + "0, false, ?, ?)",
                    orderId, productId, sellerId, BUYER_PHONE, tokenService.hash(oldToken), "ref-" + orderId,
                    Timestamp.from(now.plus(Duration.ofDays(1))), Timestamp.from(now),
                    sealed.ciphertext(), sealed.iv(), sealed.tag(),
                    Timestamp.from(now), Timestamp.from(now.plus(Duration.ofHours(24))));
            String recoverPath = "/api/v1/orders/" + orderId + "/recover-token";
            String recoverBody = "{\"buyerPhone\":\"" + BUYER_PHONE + "\"}";
            String recovered = json(recoverPath, recoverBody);
            String newToken = field(recovered, "accessToken");
            assertThat(newToken).as("recovery should return a token").isNotBlank();
            int limited = mvc.perform(post(recoverPath).contentType(MediaType.APPLICATION_JSON)
                    .content(recoverBody)).andReturn().getResponse().getStatus();
            assertThat(limited).isEqualTo(429);
            // wrong phone on another order, to cover the rejected path
            mvc.perform(post("/api/v1/orders/" + UUID.randomUUID() + "/recover-token")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"buyerPhone\":\"08099887766\"}"));

            // seeder run on an empty admins table
            jdbc.update("DELETE FROM admins");
            new InitialAdminSeeder("seed-admin@example.com", ADMIN_PASSWORD, jdbc, tx, encoder)
                    .run(new DefaultApplicationArguments());
            String adminHash = jdbc.queryForObject("SELECT password_hash FROM admins", String.class);
            // and a skipped run (table not empty) and a partial config
            new InitialAdminSeeder("seed-admin@example.com", ADMIN_PASSWORD, jdbc, tx, encoder)
                    .run(new DefaultApplicationArguments());
            new InitialAdminSeeder("seed-admin@example.com", "", jdbc, tx, encoder)
                    .run(new DefaultApplicationArguments());

            ours.setLevel(oursBefore);
            assertThat(appender.list).isNotEmpty();
            String logs = captured();
            assertThat(logs).doesNotContain(PASSWORD).doesNotContain("Wr0ng!distinctive-Guess")
                    .doesNotContain(ADMIN_PASSWORD).doesNotContain(sellerHash).doesNotContain(adminHash)
                    .doesNotContain(registerJwt).doesNotContain(loginJwt).doesNotContain(badBearer)
                    .doesNotContain(oldToken).doesNotContain(newToken).doesNotContain(tokenService.hash(oldToken))
                    .doesNotContain(BUYER_PHONE).doesNotContain("08099887766")
                    .doesNotContain("pin=" + PIN).doesNotContain("PIN " + PIN).doesNotContain(">" + PIN + "<");
        }
    }
}
