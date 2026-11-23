package com.kiosq.payment.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.notify.SellerPaymentNotifier;
import com.kiosq.order.entity.Order;
import org.springframework.beans.factory.annotation.Autowired;
import com.kiosq.order.entity.OrderState;
import com.kiosq.order.repository.OrderRepository;
import com.kiosq.order.service.OrderStateMachine;
import com.kiosq.order.service.TransitionDetails;
import com.kiosq.payment.client.FlutterwaveClient;
import com.kiosq.payment.client.PaymentVerificationException;
import com.kiosq.payment.client.TransactionNotFoundException;
import com.kiosq.payment.client.VerifyResult;
import com.kiosq.security.crypto.PinCrypto;
import com.kiosq.security.crypto.PinService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Confirms a payment with Flutterwave and moves the order from CREATED to PAID. Used by the webhook and by the
 * order page. The verify call runs outside any database transaction. The order is locked only afterwards, and its
 * state is checked again under the lock, so two concurrent confirmations give one PIN and one ledger row.
 * The webhook amount and status are never used: only the verify answer decides.
 */
@Service
public class PaymentConfirmationService {

    public static final String ACTION_PAYMENT_MISMATCH = "PAYMENT_MISMATCH";
    public static final String ACTION_PAYMENT_FLAGGED = "PAYMENT_FLAGGED_FOR_REVIEW";

    /** Where the confirmation request came from. */
    public enum Source { WEBHOOK, ORDER_PAGE }

    private static final Logger log = LoggerFactory.getLogger(PaymentConfirmationService.class);

    private final OrderRepository orderRepository;
    private final FlutterwaveClient flutterwaveClient;
    private final OrderStateMachine stateMachine;
    private final PinService pinService;
    private final AuditService auditService;
    private final TransactionTemplate tx;

    /** Optional, so unit tests can build this service without it. */
    @Autowired(required = false)
    private SellerPaymentNotifier sellerNotifier;

    public PaymentConfirmationService(OrderRepository orderRepository, FlutterwaveClient flutterwaveClient,
                                      OrderStateMachine stateMachine, PinService pinService,
                                      AuditService auditService, PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.flutterwaveClient = flutterwaveClient;
        this.stateMachine = stateMachine;
        this.pinService = pinService;
        this.auditService = auditService;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Confirms the payment for a reference. Not transactional on purpose: the verify call must not hold a connection. */
    public ConfirmOutcome confirm(String paymentReference, Source source) {
        if (paymentReference == null || paymentReference.isBlank()) {
            return new ConfirmOutcome.NotFound();
        }
        Order order = orderRepository.findByPaymentReference(paymentReference).orElse(null);
        if (order == null) {
            return new ConfirmOutcome.NotFound();
        }
        return confirmOrder(order, source);
    }

    /**
     * Confirms the payment for the order named in the request. If the reference belongs to a different order the
     * result is {@link ConfirmOutcome.ReferenceInUse} and nothing changes.
     */
    public ConfirmOutcome confirmForOrder(UUID orderId, String paymentReference, Source source) {
        if (paymentReference == null || paymentReference.isBlank()) {
            return new ConfirmOutcome.NotFound();
        }
        Order order = orderRepository.findByPaymentReference(paymentReference).orElse(null);
        if (order == null) {
            return new ConfirmOutcome.NotFound();
        }
        if (!order.getId().equals(orderId)) {
            return new ConfirmOutcome.ReferenceInUse();
        }
        return confirmOrder(order, source);
    }

    private ConfirmOutcome confirmOrder(Order order, Source source) {
        OrderState state = order.getState();
        if (state != OrderState.CREATED) {
            boolean closedUnpaid = state == OrderState.EXPIRED || state == OrderState.CANCELLED;
            if (!(closedUnpaid && source == Source.WEBHOOK)) {
                return new ConfirmOutcome.AlreadyProcessed(order.getId(), state);
            }
        }

        String reference = order.getPaymentReference();
        VerifyResult reported;
        try {
            reported = flutterwaveClient.verify(reference);
        } catch (TransactionNotFoundException e) {
            return new ConfirmOutcome.NoPaymentFound(order.getId());
        } catch (PaymentVerificationException e) {
            log.warn("Payment verification unavailable for order {}", order.getId());
            return new ConfirmOutcome.Unavailable(order.getId());
        }
        if (reported == null) {
            return new ConfirmOutcome.Unavailable(order.getId());
        }

        try {
            ConfirmOutcome outcome = tx.execute(status -> applyVerified(order.getId(), reference, reported, source));
            // The transaction has committed here. Mail problems never change the outcome.
            if (outcome instanceof ConfirmOutcome.Confirmed confirmed && sellerNotifier != null) {
                sellerNotifier.notifyPaid(confirmed.orderId());
            }
            return outcome;
        } catch (DataIntegrityViolationException e) {
            log.warn("Unique constraint hit while confirming order {}", order.getId());
            return new ConfirmOutcome.ReferenceInUse();
        }
    }

    private ConfirmOutcome applyVerified(UUID orderId, String reference, VerifyResult reported, Source source) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null) {
            return new ConfirmOutcome.NotFound();
        }
        OrderState state = order.getState();
        Verdict verdict = PaymentVerificationPolicy.check(
                new ExpectedPayment(order.getTotalKobo(), order.getPaymentReference()), reported);

        if (state == OrderState.EXPIRED || state == OrderState.CANCELLED) {
            if (source == Source.WEBHOOK && verdict instanceof Verdict.Match) {
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("state", state.name());
                details.put("paymentReference", reference);
                details.put("amountKobo", reported.amountKobo());
                auditService.recordOnce("flagged-payment:" + reference, order.getId(), ACTION_PAYMENT_FLAGGED,
                        Actor.webhook(), details);
                return new ConfirmOutcome.Flagged(order.getId(), state);
            }
            return new ConfirmOutcome.AlreadyProcessed(order.getId(), state);
        }
        if (state != OrderState.CREATED) {
            // Another request won the race. Return the current state with no writes.
            return new ConfirmOutcome.AlreadyProcessed(order.getId(), state);
        }

        if (verdict instanceof Verdict.Mismatch mismatch) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("expectedAmountKobo", mismatch.expectedAmountKobo());
            details.put("expectedCurrency", mismatch.expectedCurrency());
            details.put("expectedReference", mismatch.expectedReference());
            details.put("reportedStatus", mismatch.reportedStatus());
            details.put("reportedAmountKobo", mismatch.reportedAmountKobo());
            details.put("reportedCurrency", mismatch.reportedCurrency());
            details.put("reportedReference", mismatch.reportedReference());
            auditService.record(order.getId(), ACTION_PAYMENT_MISMATCH, state, state, actorFor(source), details);
            return new ConfirmOutcome.NotConfirmed(order.getId());
        }

        PinCrypto.Sealed sealed = pinService.generateAndEncrypt(order.getId());
        order.storeEncryptedPin(sealed.ciphertext(), sealed.iv(), sealed.tag());
        stateMachine.transition(order, OrderState.PAID, actorFor(source),
                TransitionDetails.of(Map.of("paymentReference", reference)));
        orderRepository.saveAndFlush(order);
        return new ConfirmOutcome.Confirmed(order.getId());
    }

    private static Actor actorFor(Source source) {
        return source == Source.WEBHOOK ? Actor.webhook() : Actor.buyer();
    }
}
