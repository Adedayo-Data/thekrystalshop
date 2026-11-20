package com.kiosq.seller.service;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.seller.dto.BankDetails;
import com.kiosq.seller.dto.ProfileUpdate;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes seller rows. The flush happens inside the transaction, so a unique violation is thrown
 * there, the transaction rolls back, and the exception is mapped here, outside the transaction.
 */
@Service
public class SellerAccountService {

    private static final Pattern CONSTRAINT_IN_MESSAGE = Pattern.compile("constraint \"([^\"]+)\"");

    private final SellerRepository sellers;
    private final TransactionTemplate tx;

    public SellerAccountService(SellerRepository sellers, PlatformTransactionManager txManager) {
        this.sellers = sellers;
        this.tx = new TransactionTemplate(txManager);
    }

    public Seller create(String fullName, String storeName, String email, String phone, String passwordHash) {
        try {
            return tx.execute(status ->
                    sellers.saveAndFlush(new Seller(UUID.randomUUID(), email, passwordHash, fullName, storeName, phone)));
        } catch (DataIntegrityViolationException e) {
            throw toConflict(e);
        }
    }

    public Seller updateProfile(UUID sellerId, ProfileUpdate update) {
        try {
            return tx.execute(status -> {
                Seller seller = sellers.findById(sellerId)
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
                seller.updateProfile(update.fullName(), update.storeName(), update.whatsappPhone());
                BankDetails bank = update.bankDetails();
                if (bank == null) {
                    seller.setBankDetails(null, null, null);
                } else {
                    seller.setBankDetails(bank.bankName(), bank.accountNumber(), bank.accountName());
                }
                return sellers.saveAndFlush(seller);
            });
        } catch (DataIntegrityViolationException e) {
            throw toConflict(e);
        }
    }

    /**
     * Maps a unique violation to a CONFLICT naming the field. An unknown constraint is rethrown
     * unchanged so it surfaces as INTERNAL_ERROR, never as a silent 409.
     */
    static ApiException toConflict(DataIntegrityViolationException e) {
        String constraint = constraintName(e);
        if ("sellers_email_key".equals(constraint) || "uq_sellers_email_lower".equals(constraint)) {
            return new ApiException(ErrorCode.CONFLICT, "An account with this email already exists (email).");
        }
        if ("uq_sellers_whatsapp_phone".equals(constraint)) {
            return new ApiException(ErrorCode.CONFLICT,
                    "This WhatsApp number is already used by another account (whatsappPhone).");
        }
        throw e;
    }

    private static String constraintName(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
                return cve.getConstraintName();
            }
        }
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                Matcher m = CONSTRAINT_IN_MESSAGE.matcher(t.getMessage());
                if (m.find()) {
                    return m.group(1);
                }
            }
        }
        return null;
    }
}
