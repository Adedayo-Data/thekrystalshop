package com.kiosq.payment.client;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** In-memory Flutterwave client for dev and tests. Makes no network calls. */
@Component
@Profile("!prod")
public class StubFlutterwaveClient implements FlutterwaveClient {

    /** How a configured initiation should fail. */
    public enum FailureKind { ERROR, TIMEOUT, UNPARSEABLE }

    /** A recorded initiation: the request and the body the real client would send. */
    public record InitiateCall(InitiatePaymentRequest request, String body) {}

    /** Marker for a configured verify failure. */
    private record VerifyFailure() {}

    /** Marker for a reference Flutterwave has never seen, as for a checkout the buyer never opened. */
    private record VerifyNotFound() {}

    private final Map<String, Object> verifyConfig = new ConcurrentHashMap<>();
    private final Map<String, Object> initiateConfig = new ConcurrentHashMap<>();
    private final List<InitiateCall> initiateCalls = new CopyOnWriteArrayList<>();
    private final List<String> verifyCalls = new CopyOnWriteArrayList<>();
    private volatile Duration verifyDelay = Duration.ZERO;

    // ---- configuration ----

    public void respondWith(String reference, VerifyResult result) {
        verifyConfig.put(reference, result);
    }

    public void respondNotFound(String reference) {
        verifyConfig.put(reference, new VerifyNotFound());
    }

    public void failWith(String reference) {
        verifyConfig.put(reference, new VerifyFailure());
    }

    /** Delays every verify call by the given time. */
    public void delay(Duration delay) {
        this.verifyDelay = delay == null ? Duration.ZERO : delay;
    }

    public void respondToInitiate(String reference, String checkoutLink) {
        initiateConfig.put(reference, checkoutLink);
    }

    public void failInitiate(String reference, FailureKind kind) {
        initiateConfig.put(reference, kind);
    }

    public void reset() {
        verifyConfig.clear();
        initiateConfig.clear();
        initiateCalls.clear();
        verifyCalls.clear();
        verifyDelay = Duration.ZERO;
    }

    // ---- recorded calls ----

    public List<InitiateCall> initiateCalls() {
        return List.copyOf(initiateCalls);
    }

    public List<String> verifyCalls() {
        return List.copyOf(verifyCalls);
    }

    // ---- FlutterwaveClient ----

    @Override
    public InitiatePaymentResponse initiatePayment(InitiatePaymentRequest request) {
        String body = InitiationRequestBodyWriter.write(request.paymentReference(), request.totalKobo(),
                request.currency(), request.redirectUrl(), request.customerName(), request.customerPhone(),
                request.customerEmail());
        initiateCalls.add(new InitiateCall(request, body));
        Object configured = initiateConfig.get(request.paymentReference());
        if (configured instanceof String link) {
            return new InitiatePaymentResponse(link);
        }
        if (configured instanceof FailureKind kind) {
            throw switch (kind) {
                case ERROR -> new PaymentInitiationException("Payment provider returned an error");
                case TIMEOUT -> new PaymentInitiationException("Payment provider timed out");
                case UNPARSEABLE -> new PaymentInitiationException("Unusable payment initiation reply");
            };
        }
        throw new PaymentInitiationException("No stub initiation configured for this reference");
    }

    @Override
    public VerifyResult verify(String paymentReference) {
        verifyCalls.add(paymentReference);
        Duration wait = verifyDelay;
        if (!wait.isZero()) {
            try {
                Thread.sleep(wait.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PaymentVerificationException("Verification interrupted", e);
            }
        }
        Object configured = verifyConfig.get(paymentReference);
        if (configured instanceof VerifyResult result) {
            return result;
        }
        if (configured instanceof VerifyNotFound) {
            throw new TransactionNotFoundException("No transaction for this reference");
        }
        if (configured instanceof VerifyFailure) {
            throw new PaymentVerificationException("Stub verification failure");
        }
        throw new PaymentVerificationException("No stub verification configured for this reference");
    }
}
