package com.kiosq.security.crypto;

import com.kiosq.audit.repository.AuditEntryRepository;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.order.entity.Order;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Generates, encrypts, reveals and checks delivery PINs. The plain PIN is never stored, logged or audited.
 * A decrypt failure writes one audit row in its own transaction (so it survives the caller's rollback),
 * leaves the order unchanged and raises INTERNAL_ERROR with a generic message.
 */
@Service
public class PinService {

    static final String DECRYPT_FAILED_ACTION = "PIN_DECRYPT_FAILED";
    private static final Logger LOG = LoggerFactory.getLogger(PinService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PinEncryptionKeyProvider keyProvider;
    private final AuditEntryRepository auditEntries;
    private final TransactionTemplate independentTx;

    public PinService(PinEncryptionKeyProvider keyProvider,
                      AuditEntryRepository auditEntries,
                      PlatformTransactionManager transactionManager) {
        this.keyProvider = keyProvider;
        this.auditEntries = auditEntries;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.independentTx = template;
    }

    /** A random 4-digit PIN, zero-padded, from a cryptographically secure source. */
    public String generate() {
        return String.format("%04d", RANDOM.nextInt(10_000));
    }

    /** Generates a PIN and returns it sealed for the order. The caller stores it with {@code Order.storeEncryptedPin}. */
    public PinCrypto.Sealed generateAndEncrypt(UUID orderId) {
        return PinCrypto.encrypt(keyProvider.getKey(), orderId, generate());
    }

    /** Decrypts the PIN at request time, for the buyer only. The caller must have checked the order token. */
    public String revealToBuyer(Order order) {
        return decryptOrFail(order);
    }

    /** Constant-time comparison. A submitted value that is not exactly four digits never matches. */
    public boolean matches(Order order, String submitted) {
        String stored = decryptOrFail(order);
        if (submitted == null || !submitted.matches("[0-9]{4}")) {
            return false;
        }
        return MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8),
                submitted.getBytes(StandardCharsets.UTF_8));
    }

    private String decryptOrFail(Order order) {
        try {
            if (!order.hasPin()) {
                throw new PinDecryptionException();
            }
            PinCrypto.Sealed sealed = new PinCrypto.Sealed(
                    order.getPinCiphertext(), order.getPinIv(), order.getPinTag());
            return PinCrypto.decrypt(keyProvider.getKey(), order.getId(), sealed);
        } catch (PinDecryptionException e) {
            recordDecryptFailure(order.getId());
            throw new ApiException(ErrorCode.INTERNAL_ERROR);
        }
    }

    private void recordDecryptFailure(UUID orderId) {
        try {
            independentTx.executeWithoutResult(status ->
                    auditEntries.insert(orderId, DECRYPT_FAILED_ACTION, "SYSTEM", null, null, null, null, "{}"));
        } catch (RuntimeException e) {
            // The caller still gets INTERNAL_ERROR; log the order id only.
            LOG.error("Could not write PIN decrypt failure audit row for order {}", orderId);
        }
    }
}
