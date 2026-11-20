package com.kiosq.seller.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.common.PhoneNormalizer;
import com.kiosq.common.StrictJson;
import com.kiosq.seller.dto.BankDetails;
import com.kiosq.seller.dto.ProfileUpdate;
import com.kiosq.seller.dto.SellerProfile;
import com.kiosq.seller.entity.Seller;
import com.kiosq.seller.repository.SellerRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Reads and updates the signed-in seller's own profile. Validation runs before any write. */
@Service
public class SellerProfileService {

    private static final int NAME_MAX = 100;
    private static final int PHONE_INPUT_MAX = 30;

    private final SellerRepository sellers;
    private final SellerAccountService accounts;

    public SellerProfileService(SellerRepository sellers, SellerAccountService accounts) {
        this.sellers = sellers;
        this.accounts = accounts;
    }

    public SellerProfile get(UUID sellerId) {
        Seller seller = sellers.findById(sellerId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return SellerProfile.from(seller);
    }

    public SellerProfile update(UUID sellerId, JsonNode body) {
        ProfileUpdate update = validate(body);
        sellers.findByWhatsappPhone(update.whatsappPhone()).ifPresent(other -> {
            if (!other.getId().equals(sellerId)) {
                throw new ApiException(ErrorCode.CONFLICT,
                        "This WhatsApp number is already used by another account (whatsappPhone).");
            }
        });
        return SellerProfile.from(accounts.updateProfile(sellerId, update));
    }

    /** Pure validation. Fields are checked in order and the first failure names its field. */
    static ProfileUpdate validate(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw invalid("The request body must be a JSON object.");
        }
        String fullName = name(body, "fullName");
        String storeName = name(body, "storeName");
        String rawPhone = StrictJson.text(body.get("whatsappPhone"))
                .filter(p -> p.length() <= PHONE_INPUT_MAX)
                .orElseThrow(() -> invalid("whatsappPhone is not valid."));
        String phone = PhoneNormalizer.normalize(rawPhone);
        if (phone == null) {
            throw invalid("whatsappPhone is not valid.");
        }
        return new ProfileUpdate(fullName, storeName, phone, bank(body));
    }

    private static BankDetails bank(JsonNode body) {
        boolean hasName = !StrictJson.absent(body.get("bankName"));
        boolean hasNumber = !StrictJson.absent(body.get("accountNumber"));
        boolean hasAccountName = !StrictJson.absent(body.get("accountName"));
        if (!hasName && !hasNumber && !hasAccountName) {
            return null;
        }
        String bankName = name(body, "bankName");
        String number = StrictJson.text(body.get("accountNumber")).orElse("");
        if (!number.matches("[0-9]{10}")) {
            throw invalid("accountNumber must be exactly 10 digits.");
        }
        String accountName = name(body, "accountName");
        return new BankDetails(bankName, number, accountName);
    }

    private static String name(JsonNode body, String field) {
        String value = StrictJson.text(body.get(field)).map(String::strip).orElse("");
        int length = value.codePointCount(0, value.length());
        if (length < 1 || length > NAME_MAX) {
            throw invalid(field + " must be 1 to 100 characters.");
        }
        return value;
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.VALIDATION_ERROR, message);
    }
}
