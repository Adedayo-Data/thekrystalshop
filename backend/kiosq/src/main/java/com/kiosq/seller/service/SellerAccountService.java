package com.kiosq.seller.service;

import com.kiosq.audit.service.AuditService;
import com.kiosq.common.Actor;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.SlugGenerator;
import com.kiosq.seller.dto.BankDetails;
import com.kiosq.seller.dto.ProfileUpdate;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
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
    private final AuditService audit;

    public SellerAccountService(SellerRepository sellers, PlatformTransactionManager txManager, AuditService audit) {
        this.sellers = sellers;
        this.tx = new TransactionTemplate(txManager);
        this.audit = audit;
    }

    static final String STORE_NAME_TAKEN = "This store name is already taken. Try another one.";

    /** Strict: a store name whose slug is taken or reserved is rejected with a 409. */
    public Seller create(String fullName, String storeName, String email, String phone, String passwordHash) {
        String slug = requireFreeSlug(storeName, null);
        try {
            return tx.execute(status ->
                    sellers.saveAndFlush(newSeller(fullName, storeName, email, phone, passwordHash, slug)));
        } catch (DataIntegrityViolationException e) {
            throw toConflict(e);
        }
    }

    /** For Google sign-up, where the store name is not typed by the seller: a taken slug gets a short suffix. */
    public Seller createWithAutoSlug(String fullName, String storeName, String email, String phone,
                                     String passwordHash) {
        String base = SlugGenerator.slugify(storeName);
        if (base.isEmpty()) {
            base = "store";
        }
        String slug = base;
        for (int attempt = 2; isTakenOrReserved(slug, null); attempt++) {
            String suffix = "-" + attempt;
            slug = (base.length() + suffix.length() > SlugGenerator.MAX_LENGTH
                    ? base.substring(0, SlugGenerator.MAX_LENGTH - suffix.length()) : base) + suffix;
        }
        String chosen = slug;
        try {
            return tx.execute(status ->
                    sellers.saveAndFlush(newSeller(fullName, storeName, email, phone, passwordHash, chosen)));
        } catch (DataIntegrityViolationException e) {
            throw toConflict(e);
        }
    }

    /** Saves the ?ref= tag for a new seller. A missing or invalid tag does nothing. */
    public void recordSignupSource(UUID sellerId, String rawSource) {
        String source = com.kiosq.common.SignupSource.clean(rawSource);
        if (source == null) {
            return;
        }
        tx.executeWithoutResult(status -> sellers.updateSignupSource(sellerId, source));
    }

    private static Seller newSeller(String fullName, String storeName, String email, String phone,
                                    String passwordHash, String slug) {
        Seller seller = new Seller(UUID.randomUUID(), email, passwordHash, fullName, storeName, phone);
        seller.setStoreSlug(slug);
        return seller;
    }

    /** Returns the slug for this store name, or throws when it is empty, reserved or used by another seller. */
    private String requireFreeSlug(String storeName, UUID ownerId) {
        String slug = SlugGenerator.slugify(storeName);
        if (slug.isEmpty()) {
            throw new ApiException(ErrorCode.VALIDATION_ERROR, "storeName must include letters or numbers.");
        }
        if (isTakenOrReserved(slug, ownerId)) {
            throw new ApiException(ErrorCode.CONFLICT, STORE_NAME_TAKEN);
        }
        return slug;
    }

    private boolean isTakenOrReserved(String slug, UUID ownerId) {
        if (SlugGenerator.isReserved(slug)) {
            return true;
        }
        return sellers.findByStoreSlugLower(slug)
                .filter(other -> ownerId == null || !other.getId().equals(ownerId))
                .isPresent();
    }

    public Seller updateProfile(UUID sellerId, ProfileUpdate update) {
        String newSlug = requireFreeSlug(update.storeName(), sellerId);
        try {
            return tx.execute(status -> {
                Seller seller = sellers.findById(sellerId)
                        .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
                BankDetails bank = update.bankDetails();
                auditBankChange(seller, bank);
                seller.updateProfile(update.fullName(), update.storeName(), update.whatsappPhone());
                seller.setStoreSlug(newSlug);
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
     * Records a change of payout bank details in the same transaction as the change. Only bank names and yes/no flags
     * are written, never an account number.
     */
    private void auditBankChange(Seller seller, BankDetails requested) {
        String oldBank = seller.getBankName();
        String newBank = requested == null ? null : requested.bankName();
        boolean changed = requested == null
                ? oldBank != null || seller.getAccountNumber() != null || seller.getAccountName() != null
                : !Objects.equals(oldBank, newBank)
                        || !Objects.equals(seller.getAccountNumber(), requested.accountNumber())
                        || !Objects.equals(seller.getAccountName(), requested.accountName());
        if (!changed) {
            return;
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("previousBankName", oldBank);
        details.put("newBankName", newBank);
        details.put("cleared", requested == null);
        details.put("accountNumberChanged",
                requested == null || !Objects.equals(seller.getAccountNumber(), requested.accountNumber()));
        audit.record(null, "BANK_DETAILS_CHANGED", null, null, Actor.seller(seller.getId()), details);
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
        if ("uq_sellers_store_slug".equals(constraint)) {
            return new ApiException(ErrorCode.CONFLICT, STORE_NAME_TAKEN);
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
