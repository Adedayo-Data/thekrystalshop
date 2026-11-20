package com.kiosq.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.kiosq.audit.repository.AuditEntryRepository;
import com.kiosq.audit.service.AuditService;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.dto.RecoverTokenResponse;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.support.InMemoryOrderRepository;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Feature: 02-mvp-auth-catalog, Property 19: Token recovery.
 * <p><b>Validates: Requirements 17.1, 17.3, 17.5, 17.6, 17.7, 17.8, 17.9, 17.11, 17.12, 14.10</b>
 */
class RecoverTokenPropertyTest {

    private static final String PHONE = "+2348031234567";

    /** Counts reads of the stored phone, which the service does exactly once per comparison. */
    private static final class SpyOrder extends Order {
        final AtomicInteger phoneReads = new AtomicInteger();

        SpyOrder(String hash) {
            super(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1000, 0, 0, 1000,
                    "Buyer", PHONE, "Lagos", hash, Instant.parse("2026-01-01T00:00:00Z"),
                    Instant.parse("2026-01-01T00:30:00Z"));
        }

        @Override
        public String getBuyerPhone() {
            phoneReads.incrementAndGet();
            return super.getBuyerPhone();
        }
    }

    private static final class Env {
        final TokenService tokens = new TokenService();
        final InMemoryOrderRepository repo = new InMemoryOrderRepository();
        final List<Object[]> auditRows = new ArrayList<>();
        final RecoverTokenService service;
        final SpyOrder order;
        final String originalToken;

        Env(OrderState state) throws ReflectiveOperationException {
            TokenService.IssuedToken issued = tokens.issue();
            originalToken = issued.token();
            order = new SpyOrder(issued.hash());
            Field f = Order.class.getDeclaredField("state");
            f.setAccessible(true);
            f.set(order, state);
            repo.add(order);
            AuditEntryRepository auditRepo = (AuditEntryRepository) Proxy.newProxyInstance(
                    AuditEntryRepository.class.getClassLoader(), new Class<?>[] {AuditEntryRepository.class},
                    (p, m, a) -> {
                        if (m.getName().equals("insert")) {
                            auditRows.add(a);
                            return 1;
                        }
                        return switch (m.getName()) {
                            case "hashCode" -> System.identityHashCode(p);
                            case "equals" -> p == a[0];
                            default -> "AuditFake";
                        };
                    });
            service = new RecoverTokenService(repo.repository, tokens,
                    new AuditService(auditRepo, new ObjectMapper()));
        }
    }

    @Provide
    Arbitrary<OrderState> states() {
        return Arbitraries.of(OrderState.values());
    }

    @Provide
    Arbitrary<String> wrongPhones() {
        return Arbitraries.strings().numeric().ofMinLength(1).ofMaxLength(13).map(s -> "+234" + s)
                .filter(s -> !s.equals(PHONE));
    }

    @Property(tries = 200)
    void blockedStatesAndWrongPhonesGiveIdenticalForbiddenWithNoWrite(
            @ForAll("states") OrderState state, @ForAll("wrongPhones") String wrong) throws Exception {
        Env env = new Env(state);
        String hashBefore = env.order.getAccessTokenHash();
        boolean allowed = RecoverTokenService.RECOVERY_ALLOWED_STATES.contains(state);

        List<String> messages = new ArrayList<>();
        List<ApiException> failures = new ArrayList<>();
        if (!allowed) {
            failures.add(fail(env, env.order.getId(), PHONE));
        }
        failures.add(fail(env, env.order.getId(), wrong));
        failures.add(fail(env, UUID.randomUUID(), PHONE));
        failures.add(fail(env, null, PHONE));
        for (ApiException e : failures) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.FORBIDDEN);
            messages.add(e.getMessage());
        }
        assertThat(messages).containsOnly(messages.get(0));
        assertThat(env.order.getAccessTokenHash()).isEqualTo(hashBefore);
        assertThat(env.auditRows).isEmpty();
    }

    @Property(tries = 200)
    void phoneIsComparedExactlyOncePerRequestForAnExistingOrder(
            @ForAll("states") OrderState state, @ForAll("wrongPhones") String wrong,
            @ForAll boolean useCorrectPhone) throws Exception {
        Env env = new Env(state);
        String phone = useCorrectPhone ? PHONE : wrong;
        try {
            env.service.recover(env.order.getId(), phone);
        } catch (ApiException expected) {
            // counted below
        }
        assertThat(env.order.phoneReads.get()).isEqualTo(1);
    }

    @Property(tries = 200)
    void onlyTheLastOfNRecoveriesIsValid(
            @ForAll("allowedStates") OrderState state,
            @ForAll("counts") int n) throws Exception {
        Env env = new Env(state);
        List<String> issued = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            RecoverTokenResponse r = env.service.recover(env.order.getId(), PHONE);
            issued.add(r.accessToken());
            assertThat(env.order.getState()).isEqualTo(state);
        }
        String stored = env.order.getAccessTokenHash();
        assertThat(env.tokens.matches(env.originalToken, stored)).isFalse();
        for (int i = 0; i < n; i++) {
            assertThat(env.tokens.matches(issued.get(i), stored)).isEqualTo(i == n - 1);
        }
        assertThat(env.auditRows).hasSize(n);
        for (Object[] row : env.auditRows) {
            assertThat(row[1]).isEqualTo("ORDER_TOKEN_RECOVERED");
            assertThat(row[2]).isEqualTo("BUYER");
            assertThat((String) row[7]).isEqualTo("{\"state\":\"" + state.name() + "\"}");
            assertThat(String.valueOf(row[7])).doesNotContain(issued.get(n - 1)).doesNotContain(PHONE);
        }
    }

    @Provide
    Arbitrary<OrderState> allowedStates() {
        return Arbitraries.of(RecoverTokenService.RECOVERY_ALLOWED_STATES.toArray(OrderState[]::new));
    }

    @Provide
    Arbitrary<Integer> counts() {
        return Arbitraries.integers().between(1, 6);
    }

    private static ApiException fail(Env env, UUID id, String phone) {
        List<ApiException> out = new ArrayList<>();
        assertThatThrownBy(() -> env.service.recover(id, phone)).isInstanceOf(ApiException.class)
                .satisfies(e -> out.add((ApiException) e));
        return out.get(0);
    }
}
