package com.kiosq.seller.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import com.kiosq.seller.dto.BankDetails;
import com.kiosq.seller.dto.ProfileUpdate;
import com.kiosq.seller.repository.SellerRepository;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Feature: 02-mvp-auth-catalog, Property 4: Bank details are all or none and well formed.
 * <p>
 * <b>Validates: Requirements 5.3, 5.4, 5.5, 5.12</b>
 */
class BankDetailsPropertyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String[] BANK_FIELDS = {"bankName", "accountNumber", "accountName"};

    /** A value for one bank field: absent, JSON null, valid, or one of several invalid kinds. */
    private enum Kind { ABSENT, NULL, VALID, EMPTY, BLANK, TOO_LONG, NOT_STRING }

    private record Field(Kind kind, String text, int pad) {
    }

    @Provide
    Arbitrary<Field> nameField() {
        return Combinators.combine(
                Arbitraries.of(Kind.values()),
                Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(100),
                Arbitraries.integers().between(0, 3)).as(Field::new);
    }

    @Provide
    Arbitrary<Field> numberField() {
        Arbitrary<String> digits = Arbitraries.strings().numeric().ofLength(10);
        return Combinators.combine(Arbitraries.of(Kind.values()), digits, Arbitraries.integers().between(0, 3))
                .as(Field::new);
    }

    @Provide
    Arbitrary<String> badNumbers() {
        Arbitrary<String> wrongLength = Arbitraries.strings().numeric().ofMinLength(0).ofMaxLength(20)
                .filter(s -> s.length() != 10);
        Arbitrary<String> nonDigit = Arbitraries.strings().numeric().ofLength(9)
                .flatMap(s -> Arbitraries.of("a", "-", " ", "+", "\u0663").map(c -> s + c));
        Arbitrary<String> padded = Arbitraries.strings().numeric().ofLength(10)
                .flatMap(s -> Arbitraries.of(" " + s, s + " ", s + "\n"));
        return Arbitraries.oneOf(wrongLength, nonDigit, padded);
    }

    private static void put(ObjectNode body, String name, Field f, boolean numeric) {
        switch (f.kind()) {
            case ABSENT -> { }
            case NULL -> body.putNull(name);
            case VALID -> {
                String pad = " ".repeat(f.pad());
                // Only names may carry surrounding whitespace; account numbers must be exactly 10 digits.
                body.put(name, numeric ? f.text() : pad + f.text() + pad);
            }
            case EMPTY -> body.put(name, "");
            case BLANK -> body.put(name, " ".repeat(1 + f.pad()));
            case TOO_LONG -> body.put(name, numeric ? f.text() + "1" : "a".repeat(101));
            case NOT_STRING -> body.put(name, 1234567890L);
        }
    }

    private static boolean valid(Kind k) {
        return k == Kind.VALID;
    }

    private static boolean absent(Kind k) {
        return k == Kind.ABSENT || k == Kind.NULL;
    }

    private static ObjectNode baseBody() {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("fullName", "Ada Obi");
        body.put("storeName", "Ada Fabrics");
        body.put("whatsappPhone", "08031234567");
        return body;
    }

    @Property(tries = 500)
    void bankDetailsAreAllOrNoneAndWellFormed(
            @ForAll("nameField") Field bankName,
            @ForAll("numberField") Field accountNumber,
            @ForAll("nameField") Field accountName) {
        // TOO_LONG for the number is 11 digits, still "not valid"; make the three fields explicit.
        Field[] fields = {bankName, accountNumber, accountName};
        ObjectNode body = baseBody();
        put(body, "bankName", bankName, false);
        put(body, "accountNumber", accountNumber, true);
        put(body, "accountName", accountName, false);

        boolean allAbsent = absent(bankName.kind()) && absent(accountNumber.kind()) && absent(accountName.kind());
        boolean allValid = valid(bankName.kind()) && valid(accountNumber.kind()) && valid(accountName.kind());

        if (allAbsent) {
            assertThat(SellerProfileService.validate(body).bankDetails()).isNull();
        } else if (allValid) {
            BankDetails bank = SellerProfileService.validate(body).bankDetails();
            assertThat(bank).isNotNull();
            assertThat(bank.bankName()).isEqualTo(bankName.text());
            assertThat(bank.accountNumber()).isEqualTo(accountNumber.text()).matches("[0-9]{10}");
            assertThat(bank.accountName()).isEqualTo(accountName.text());
        } else {
            // Partial or invalid: rejected with VALIDATION_ERROR. A partial set whose first present field is
            // fine is reported on the first field that is missing or bad, in order.
            String expected = null;
            for (int i = 0; i < 3 && expected == null; i++) {
                if (!valid(fields[i].kind())) {
                    expected = BANK_FIELDS[i];
                }
            }
            String field = expected;
            assertThatThrownBy(() -> SellerProfileService.validate(body))
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                        assertThat(e.getMessage()).contains(field);
                    });
        }
    }

    @Property(tries = 300)
    void anyMalformedAccountNumberIsRejected(@ForAll("badNumbers") String number) {
        ObjectNode body = baseBody();
        body.put("bankName", "GTBank");
        body.put("accountNumber", number);
        body.put("accountName", "Ada Obi");
        assertThatThrownBy(() -> SellerProfileService.validate(body))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                    assertThat(e.getMessage()).contains("accountNumber");
                });
    }

    @Property(tries = 200)
    void rejectedBankDetailsNeverReachTheWrite(
            @ForAll("nameField") Field bankName,
            @ForAll("numberField") Field accountNumber,
            @ForAll("nameField") Field accountName) {
        boolean ok = (absent(bankName.kind()) && absent(accountNumber.kind()) && absent(accountName.kind()))
                || (valid(bankName.kind()) && valid(accountNumber.kind()) && valid(accountName.kind()));
        if (ok) {
            return;
        }
        ObjectNode body = baseBody();
        put(body, "bankName", bankName, false);
        put(body, "accountNumber", accountNumber, true);
        put(body, "accountName", accountName, false);
        SellerRepository sellers = mock(SellerRepository.class);
        SellerAccountService accounts = mock(SellerAccountService.class);
        com.kiosq.auth.service.StepUpTokenService stepUp = mock(com.kiosq.auth.service.StepUpTokenService.class);
        SellerProfileService service = new SellerProfileService(sellers, accounts, stepUp);

        assertThatThrownBy(() -> service.update(UUID.randomUUID(), (JsonNode) body, null))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(sellers, accounts, stepUp);
    }

    @Property(tries = 100)
    void validProfileFieldsAreNotChangedByBankDetails(
            @ForAll("nameField") Field bankName) {
        ObjectNode body = baseBody();
        put(body, "bankName", bankName, false);
        ProfileUpdate result;
        try {
            result = SellerProfileService.validate(body);
        } catch (ApiException e) {
            assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
            return;
        }
        assertThat(result.bankDetails()).isNull();
        assertThat(result.fullName()).isEqualTo("Ada Obi");
    }
}
