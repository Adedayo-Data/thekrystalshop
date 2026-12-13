package com.kiosq.seller.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.kiosq.common.ApiException;
import com.kiosq.common.ErrorCode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class SellerAccountServiceConflictTest {

    /** Every unique constraint or index on sellers. A new one must be added here and mapped in toConflict. */
    private static final Set<String> EMAIL_CONSTRAINTS = Set.of("sellers_email_key", "uq_sellers_email_lower");
    private static final Set<String> PHONE_CONSTRAINTS = Set.of("uq_sellers_whatsapp_phone");
    private static final Set<String> SLUG_CONSTRAINTS = Set.of("uq_sellers_store_slug");

    private static DataIntegrityViolationException violation(String constraint) {
        var cve = new ConstraintViolationException("dup", null, "", constraint);
        return new DataIntegrityViolationException("dup", cve);
    }

    @Test
    void emailConstraintsMapToEmailConflict() {
        for (String name : EMAIL_CONSTRAINTS) {
            ApiException ex = SellerAccountService.toConflict(violation(name));
            assertThat(ex.getMessage()).as(name).contains("(email)");
            assertThat(ex.getCode()).as(name).isEqualTo(ErrorCode.CONFLICT);
        }
    }

    @Test
    void phoneConstraintMapsToWhatsappPhoneConflict() {
        for (String name : PHONE_CONSTRAINTS) {
            ApiException ex = SellerAccountService.toConflict(violation(name));
            assertThat(ex.getMessage()).as(name).contains("(whatsappPhone)");
            assertThat(ex.getCode()).as(name).isEqualTo(ErrorCode.CONFLICT);
        }
    }

    @Test
    void storeSlugConstraintMapsToStoreNameTaken() {
        for (String name : SLUG_CONSTRAINTS) {
            ApiException ex = SellerAccountService.toConflict(violation(name));
            assertThat(ex.getMessage()).as(name).isEqualTo(SellerAccountService.STORE_NAME_TAKEN);
            assertThat(ex.getCode()).as(name).isEqualTo(ErrorCode.CONFLICT);
        }
    }

    @Test
    void constraintNameIsReadFromDriverMessageWhenNoHibernateCause() {
        var e = new DataIntegrityViolationException(
                "x", new RuntimeException("duplicate key value violates unique constraint \"uq_sellers_whatsapp_phone\""));
        assertThat(SellerAccountService.toConflict(e).getMessage()).contains("(whatsappPhone)");
    }

    @Test
    void unknownConstraintIsRethrownUnchanged() {
        DataIntegrityViolationException e = violation("some_other_constraint");
        assertThatThrownBy(() -> SellerAccountService.toConflict(e)).isSameAs(e);
    }

    @Test
    void missingConstraintNameIsRethrownUnchanged() {
        var e = new DataIntegrityViolationException("no name");
        assertThatThrownBy(() -> SellerAccountService.toConflict(e)).isSameAs(e);
    }

    @Test
    void everyUniqueIndexOnSellersInMigrationsIsMapped() throws IOException {
        Pattern p = Pattern.compile("CREATE\\s+UNIQUE\\s+INDEX\\s+(\\w+)\\s+ON\\s+sellers\\b", Pattern.CASE_INSENSITIVE);
        Set<String> mapped = new HashSet<>(EMAIL_CONSTRAINTS);
        mapped.addAll(PHONE_CONSTRAINTS);
        mapped.addAll(SLUG_CONSTRAINTS);
        Path dir = Path.of("src/main/resources/db/migration");
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(f -> f.toString().endsWith(".sql")).toList();
        }
        Set<String> found = new HashSet<>();
        for (Path f : files) {
            Matcher m = p.matcher(Files.readString(f));
            while (m.find()) {
                found.add(m.group(1));
            }
        }
        assertThat(found).isNotEmpty();
        assertThat(mapped).containsAll(found);
    }
}
