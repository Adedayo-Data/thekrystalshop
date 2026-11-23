package com.kiosq.seller.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A seller. Has no role field; admin rights live only in the separate admins table. */
@Entity
@Table(name = "sellers")
public class Seller {

    @Id
    private UUID id;

    @Column(name = "email", nullable = false, unique = true, length = 254)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @Column(name = "store_name", nullable = false, length = 100)
    private String storeName;

    @Column(name = "store_slug", length = 60)
    private String storeSlug;

    @Column(name = "signup_source", length = 40)
    private String signupSource;

    @Column(name = "whatsapp_phone", length = 20)
    private String whatsappPhone;

    @Column(name = "bank_name", length = 100)
    private String bankName;

    @Column(name = "account_number", length = 10)
    private String accountNumber;

    @Column(name = "account_name", length = 100)
    private String accountName;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Seller() {
    }

    public Seller(UUID id, String email, String passwordHash, String displayName) {
        this(id, email, passwordHash, displayName, displayName, null);
    }

    public Seller(UUID id, String email, String passwordHash, String displayName,
                  String storeName, String whatsappPhone) {
        this.id = id;
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.storeName = storeName;
        this.whatsappPhone = whatsappPhone;
        this.createdAt = Instant.now();
    }

    /** Updates the profile fields that are not bank details. */
    public void updateProfile(String fullName, String storeName, String whatsappPhone) {
        this.displayName = fullName;
        this.storeName = storeName;
        this.whatsappPhone = whatsappPhone;
    }

    /** Bank details are all set or all null (database CHECK). */
    public void setBankDetails(String bankName, String accountNumber, String accountName) {
        this.bankName = bankName;
        this.accountNumber = accountNumber;
        this.accountName = accountName;
    }

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getStoreName() { return storeName; }
    public String getStoreSlug() { return storeSlug; }
    public String getSignupSource() { return signupSource; }
    public void setStoreSlug(String storeSlug) { this.storeSlug = storeSlug; }
    public String getWhatsappPhone() { return whatsappPhone; }
    public String getBankName() { return bankName; }
    public String getAccountNumber() { return accountNumber; }
    public String getAccountName() { return accountName; }
    public Instant getCreatedAt() { return createdAt; }
}
