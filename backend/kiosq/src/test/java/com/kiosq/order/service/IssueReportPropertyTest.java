package com.kiosq.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.dispute.entity.Dispute;
import com.kiosq.dispute.entity.DisputeStatus;
import com.kiosq.dispute.repository.DisputeRepository;
import com.kiosq.notify.StubNotifier;
import com.kiosq.order.dto.BuyerActionResponse;
import com.kiosq.order.dto.ReportIssueRequest;
import com.kiosq.order.entity.Order;
import com.kiosq.order.entity.OrderState;
import com.kiosq.release.service.ReleaseJob;
import com.kiosq.release.service.ReleaseProperties;
import com.kiosq.support.InMemoryEscrowFakes;
import com.kiosq.support.InMemoryOrderRepository;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

class IssueReportPropertyTest {

    private static final Instant DELIVERED_AT = Instant.parse("2026-01-01T12:00:00Z");
    private static final Instant DEADLINE = DELIVERED_AT.plus(Duration.ofHours(24));
    private static final List<String> REASONS =
            List.of("NOT_DELIVERED_OR_DELAYED", "NOT_AS_DESCRIBED", "DAMAGED", "OTHER");

    private static final class Env {
        final InMemoryEscrowFakes fakes = new InMemoryEscrowFakes();
        final InMemoryOrderRepository repo = new InMemoryOrderRepository();
        final List<Dispute> disputes = new ArrayList<>();
        final TokenService tokens = new TokenService();
        final String token;
        final Order order;
        final BuyerActionService service;
        final ReleaseJob job;

        Env(Instant now) throws ReflectiveOperationException {
            fakes.clock.set(now);
            TokenService.IssuedToken issued = tokens.issue();
            token = issued.token();
            Instant created = DELIVERED_AT.minus(Duration.ofDays(2));
            order = new Order(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1000, 0, 0, 1000,
                    "Buyer", "08000000000", "Lagos", issued.hash(), created, created.plus(Duration.ofMinutes(30)));
            Field state = Order.class.getDeclaredField("state");
            state.setAccessible(true);
            state.set(order, OrderState.DELIVERED);
            order.setDeliveredAt(DELIVERED_AT);
            order.setInspectionDeadline(DEADLINE);
            repo.add(order);
            DisputeRepository disputeRepo = (DisputeRepository) Proxy.newProxyInstance(
                    DisputeRepository.class.getClassLoader(), new Class<?>[] {DisputeRepository.class},
                    (p, m, a) -> switch (m.getName()) {
                        case "save" -> {
                            disputes.add((Dispute) a[0]);
                            yield a[0];
                        }
                        case "findByOrderId" -> disputes.stream().filter(d -> d.getOrderId().equals(a[0])).findFirst();
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == a[0];
                        case "toString" -> "DisputeRepositoryFake";
                        default -> throw new UnsupportedOperationException(m.getName());
                    });
            service = new BuyerActionService(repo.repository, disputeRepo, fakes.stateMachine, tokens, fakes.clock);
            job = new ReleaseJob(repo.repository, fakes.stateMachine, fakes.auditService, new StubNotifier(),
                    new ReleaseProperties(), fakes.clock, new NoopTx());
        }
    }

    record Report(String reason, String note, List<String> photos) {
    }

    @Provide
    Arbitrary<Report> reports() {
        Arbitrary<String> reason = Arbitraries.oneOf(Arbitraries.of(REASONS.toArray(String[]::new)),
                Arbitraries.of("", "damaged", "REFUND", "LATE"), Arbitraries.just((String) null));
        Arbitrary<String> note = Arbitraries.oneOf(
                Arbitraries.strings().alpha().ofMaxLength(1000),
                Arbitraries.strings().alpha().ofMinLength(1001).ofMaxLength(1100),
                Arbitraries.just((String) null));
        Arbitrary<String> url = Arbitraries.oneOf(
                Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(20)
                        .map(s -> "https://cdn.example.com/" + s + ".jpg"),
                Arbitraries.of("not a url", "ftp://x.com/a.jpg", "https://", "", "/relative/a.jpg", "http://[bad"));
        Arbitrary<List<String>> photos = url.list().ofMaxSize(7);
        return net.jqwik.api.Combinators.combine(reason, note, photos).as(Report::new);
    }

    @Provide
    Arbitrary<Long> offsets() {
        // Seconds from the deadline, with the exact boundary and its neighbours always likely.
        return Arbitraries.oneOf(Arbitraries.of(-1L, 0L, 1L), Arbitraries.longs().between(-86_400L, 86_400L));
    }

    private static boolean validUrl(String u) {
        return u.startsWith("https://cdn.example.com/");
    }

    // Feature: order-lifecycle-escrow, Property 16: Issue report validation
    // **Validates: Requirements 10.3, 10.4, 10.11**
    @Property(tries = 1000)
    void reportAcceptedIffValid(@ForAll("reports") Report r) throws Exception {
        Env env = new Env(DEADLINE.minusSeconds(60));
        boolean reasonOk = r.reason() != null && REASONS.contains(r.reason());
        boolean noteOk = r.note() == null || r.note().length() <= 1000;
        boolean photosOk = r.photos().size() <= 5 && r.photos().stream().allMatch(IssueReportPropertyTest::validUrl);
        boolean photoRuleOk = reasonOk && ("NOT_DELIVERED_OR_DELAYED".equals(r.reason()) || !r.photos().isEmpty());
        boolean valid = reasonOk && noteOk && photosOk && photoRuleOk;
        int auditBefore = env.fakes.auditRows.size();

        ReportIssueRequest request = new ReportIssueRequest(r.reason(), r.note(), r.photos());
        if (valid) {
            BuyerActionResponse res = env.service.reportIssue(env.order.getId(), env.token, request);
            assertThat(res.state()).isEqualTo("DISPUTED");
            assertThat(env.order.getState()).isEqualTo(OrderState.DISPUTED);
            assertThat(env.disputes).hasSize(1);
            Dispute d = env.disputes.get(0);
            assertThat(d.getStatus()).isEqualTo(DisputeStatus.OPEN);
            assertThat(d.getReason().name()).isEqualTo(r.reason());
            assertThat(d.getPhotoUrls()).containsExactlyElementsOf(r.photos());
            assertThat(env.fakes.auditRows).hasSize(auditBefore + 1);
        } else {
            assertThatThrownBy(() -> env.service.reportIssue(env.order.getId(), env.token, request))
                    .isInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException) e).getCode()).isIn(
                            ErrorCode.VALIDATION_ERROR, ErrorCode.PHOTOS_REQUIRED));
            assertThat(env.order.getState()).isEqualTo(OrderState.DELIVERED);
            assertThat(env.disputes).isEmpty();
            assertThat(env.fakes.auditRows).hasSize(auditBefore);
        }
    }

    // Feature: order-lifecycle-escrow, Property 17: Inspection window boundary
    // **Validates: Requirements 10.2, 10.5, 11.5**
    @Property(tries = 500)
    void reportOnlyAcceptedUpToDeadline(@ForAll("offsets") long offsetSeconds, @ForAll boolean jobRunsFirst)
            throws Exception {
        Instant t = DEADLINE.plusSeconds(offsetSeconds);
        Env env = new Env(t);
        if (jobRunsFirst) {
            // One pass at time T: at most the first confirmation request, so the order stays DELIVERED.
            env.job.runOnce();
            env.job.runOnce();
            assertThat(env.order.getState()).isEqualTo(OrderState.DELIVERED);
        }
        ReportIssueRequest request = new ReportIssueRequest("DAMAGED", "broken",
                List.of("https://cdn.example.com/a.jpg"));
        int auditBefore = env.fakes.auditRows.size();

        if (!t.isAfter(DEADLINE)) {
            BuyerActionResponse res = env.service.reportIssue(env.order.getId(), env.token, request);
            assertThat(res.state()).isEqualTo("DISPUTED");
            assertThat(env.disputes).hasSize(1);
            assertThat(env.fakes.auditRows).hasSize(auditBefore + 1);
        } else {
            assertThatThrownBy(() -> env.service.reportIssue(env.order.getId(), env.token, request))
                    .isInstanceOf(ApiException.class)
                    .satisfies(e -> assertThat(((ApiException) e).getCode())
                            .isEqualTo(ErrorCode.INSPECTION_WINDOW_CLOSED));
            assertThat(env.order.getState()).isEqualTo(OrderState.DELIVERED);
            assertThat(env.disputes).isEmpty();
            assertThat(env.fakes.auditRows).hasSize(auditBefore);
        }
    }

    @SuppressWarnings("unused")
    private static <T> Optional<T> unused() {
        return Optional.empty();
    }

    private static final class NoopTx implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
