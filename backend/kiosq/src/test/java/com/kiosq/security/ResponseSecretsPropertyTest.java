package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.kiosq.auth.dto.AdminAuthResponse;
import com.kiosq.auth.dto.AdminProfile;
import com.kiosq.auth.dto.SellerAuthResponse;
import com.kiosq.order.dto.OrderView;
import com.kiosq.order.dto.RecoverTokenResponse;
import com.kiosq.order.dto.SellerOrderDetail;
import com.kiosq.order.dto.SellerOrderSummary;
import com.kiosq.order.entity.DeliveryMethod;
import com.kiosq.order.entity.OrderState;
import com.kiosq.product.dto.PublicProductView;
import com.kiosq.seller.dto.DashboardSummary;
import com.kiosq.seller.dto.SellerProfile;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.Test;

/**
 * Feature: 02-mvp-auth-catalog, Property 20: New response types never carry secrets.
 *
 * <p><b>Validates: Requirements 1.10, 5.9, 9.6, 10.5, 10.6, 11.2, 12.4, 15.11, 14.4</b>
 */
class ResponseSecretsPropertyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    /** Names no response may ever contain (exact, lower-cased). */
    private static final Set<String> ALWAYS_FORBIDDEN = Set.of(
            "password", "passwordhash", "hash", "accesstokenhash", "paymentreference", "txref",
            "checkoutlink", "paymentlink", "sellerfeekobo", "sellerfeebps", "buyerfeebps",
            "failedattempts", "pinattempts", "pinfailedattempts", "pinciphertext", "pinhash");

    private static final Set<String> SELLER_ONLY_BANK = Set.of("bankname", "accountnumber", "accountname");
    private static final Set<String> CONTACT = Set.of("email", "phone", "whatsappphone", "buyerphone");

    // ---------- generators ----------

    private static Arbitrary<String> text() {
        return Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(20);
    }

    private static Arbitrary<UUID> uuid() {
        return Arbitraries.randomValue(r -> new UUID(r.nextLong(), r.nextLong()));
    }

    private static Arbitrary<Instant> instant() {
        return Arbitraries.longs().between(0, 4_000_000_000L).map(Instant::ofEpochSecond);
    }

    private static Arbitrary<Long> kobo() {
        return Arbitraries.longs().between(0, 10_000_000_000L);
    }

    @Provide
    Arbitrary<SellerProfile> profiles() {
        Arbitrary<List<String>> strs = text().list().ofSize(7);
        return Combinators.combine(uuid(), strs, instant())
                .as((id, l, t) -> new SellerProfile(id, l.get(0), l.get(1), l.get(2), l.get(3), l.get(4),
                        l.get(5), l.get(6), t));
    }

    @Provide
    Arbitrary<OrderView> orderViews() {
        Arbitrary<OrderState> st = Arbitraries.of(OrderState.class);
        Arbitrary<DeliveryMethod> dm = Arbitraries.of(DeliveryMethod.class);
        return Combinators.combine(uuid(), st, kobo(), text(), text(), dm, instant(), text())
                .as((id, s, price, name, addr, m, t, pin) -> new OrderView(id, s, id, price, 0L, price, name,
                        addr, m, t, t, t, t, t, t, "#PIN#" + pin, name, "https://res.cloudinary.com/x/image/upload/a.jpg", name));
    }

    @Provide
    Arbitrary<SellerOrderDetail> sellerDetails() {
        Arbitrary<OrderState> st = Arbitraries.of(OrderState.class);
        Arbitrary<DeliveryMethod> dm = Arbitraries.of(DeliveryMethod.class);
        return Combinators.combine(uuid(), st, kobo(), text(), text(), dm, instant(), Arbitraries.of(true, false))
                .as((id, s, price, name, addr, m, t, locked) -> new SellerOrderDetail(id, id, name, s, price,
                        name, t, t, t, t, "08031234567", addr, m, t, "https://res.cloudinary.com/x/image/upload/a.jpg",
                        price, locked));
    }

    // ---------- helpers ----------

    private static void collectNames(JsonNode n, Set<String> out) {
        if (n.isObject()) {
            n.fieldNames().forEachRemaining(f -> {
                out.add(f);
                collectNames(n.get(f), out);
            });
        } else if (n.isArray()) {
            n.forEach(c -> collectNames(c, out));
        }
    }

    private static Set<String> names(Object o) throws IOException {
        Set<String> out = new HashSet<>();
        collectNames(MAPPER.readTree(MAPPER.writeValueAsString(o)), out);
        Set<String> lower = new HashSet<>();
        out.forEach(s -> lower.add(s.toLowerCase(Locale.ROOT)));
        return lower;
    }

    private static boolean isPinName(String lower) {
        return lower.startsWith("pin");
    }

    private static void assertNoAlwaysForbidden(Set<String> names, String type) {
        for (String n : names) {
            assertThat(ALWAYS_FORBIDDEN).as(type + " field " + n).doesNotContain(n);
            assertThat(n).as(type + " field " + n).doesNotContain("password");
            assertThat(n).as(type + " field " + n).doesNotContain("floorprice");
        }
    }

    private static void assertNoContactOrBank(Set<String> names, String type) {
        for (String n : names) {
            assertThat(SELLER_ONLY_BANK).as(type + " field " + n).doesNotContain(n);
            assertThat(CONTACT).as(type + " field " + n).doesNotContain(n);
            assertThat(isPinName(n)).as(type + " pin field " + n).isFalse();
        }
    }

    // ---------- properties ----------

    @Property(tries = 100)
    void sellerAuthResponseHasBankOnlyInProfileAndNoSecrets(@ForAll("profiles") SellerProfile p) throws IOException {
        Set<String> n = names(SellerAuthResponse.of("jwt", p));
        assertNoAlwaysForbidden(n, "SellerAuthResponse");
        assertThat(n).contains("token", "profile");
        assertThat(names(p)).contains("bankname", "accountnumber", "accountname");
        assertThat(names(p)).noneMatch(ResponseSecretsPropertyTest::isPinName);
    }

    @Property(tries = 100)
    void adminAuthResponseCarriesNoSecrets(@ForAll("uuids") UUID id, @ForAll("texts") String email)
            throws IOException {
        Set<String> n = names(AdminAuthResponse.of("jwt", new AdminProfile(id, email)));
        assertNoAlwaysForbidden(n, "AdminAuthResponse");
        assertNoContactOrBankExceptEmail(n);
    }

    private static void assertNoContactOrBankExceptEmail(Set<String> n) {
        assertThat(n).doesNotContainAnyElementsOf(SELLER_ONLY_BANK);
    }

    @Provide
    Arbitrary<UUID> uuids() {
        return uuid();
    }

    @Provide
    Arbitrary<String> texts() {
        return text();
    }

    @Property(tries = 100)
    void buyerFacingTypesCarryNoSellerContactBankOrFloor(@ForAll("texts") String s, @ForAll("uuids") UUID id)
            throws IOException {
        PublicProductView pv = new PublicProductView(id, s, s, "https://res.cloudinary.com/x/image/upload/a.jpg",
                1000L, s);
        Set<String> n = names(pv);
        assertNoAlwaysForbidden(n, "PublicProductView");
        assertNoContactOrBank(n, "PublicProductView");

        Set<String> r = names(new RecoverTokenResponse(s));
        assertThat(r).containsExactly("accesstoken");
    }

    @Property(tries = 100)
    void orderViewHasPinOnlyAsDeliveryPin(@ForAll("orderViews") OrderView v) throws IOException {
        Set<String> n = names(v);
        assertNoAlwaysForbidden(n, "OrderView");
        for (String f : n) {
            if (isPinName(f)) {
                assertThat(f).isEqualTo("deliverypin");
            }
        }
        assertThat(n).doesNotContainAnyElementsOf(SELLER_ONLY_BANK);
        assertThat(n).doesNotContainAnyElementsOf(CONTACT);
        assertThat(n).doesNotContain("accesstoken");
        // the PIN is never printed by toString (logs)
        assertThat(v.toString()).doesNotContain(v.deliveryPin());
    }

    @Property(tries = 100)
    void sellerOrderTypesNeverCarryPinTokenOrReference(@ForAll("sellerDetails") SellerOrderDetail d)
            throws IOException {
        Set<String> n = names(d);
        assertNoAlwaysForbidden(n, "SellerOrderDetail");
        for (String f : n) {
            if (isPinName(f)) {
                assertThat(f).isEqualTo("pinlocked");
            }
        }
        assertThat(n).doesNotContain("deliverypin", "accesstoken", "paymentreference");

        SellerOrderSummary s = new SellerOrderSummary(d.orderId(), d.productId(), d.productName(), d.state(),
                d.totalKobo(), d.buyerName(), d.createdAt(), d.paidAt(), d.dispatchedAt(), d.deliveredAt(), null);
        Set<String> sn = names(s);
        assertNoAlwaysForbidden(sn, "SellerOrderSummary");
        assertThat(sn).noneMatch(ResponseSecretsPropertyTest::isPinName);
        assertThat(sn).doesNotContain("buyerphone", "deliveryaddress");
        // D-004: the image key is absent when null and present when the order has an image
        assertThat(sn).doesNotContain("productimageurl");
        SellerOrderSummary withImage = new SellerOrderSummary(d.orderId(), d.productId(), d.productName(),
                d.state(), d.totalKobo(), d.buyerName(), d.createdAt(), d.paidAt(), d.dispatchedAt(),
                d.deliveredAt(), "https://res.cloudinary.com/kiosq-test/image/upload/a.jpg");
        Set<String> wn = names(withImage);
        assertThat(wn).contains("productimageurl");
        assertNoAlwaysForbidden(wn, "SellerOrderSummary with image");
        assertThat(wn).noneMatch(ResponseSecretsPropertyTest::isPinName);
        assertThat(wn).doesNotContain("buyerphone", "deliveryaddress", "accesstoken", "paymentreference");
    }

    @Property(tries = 50)
    void dashboardHasExactlyFourNumericFields(@ForAll long a, @ForAll long b, @ForAll long c, @ForAll long d)
            throws IOException {
        JsonNode node = MAPPER.readTree(MAPPER.writeValueAsString(new DashboardSummary(a, b, c, d)));
        assertThat(node.size()).isEqualTo(4);
        node.forEach(v -> assertThat(v.isIntegralNumber()).isTrue());
    }

    // ---------- reflection scan of *.dto packages ----------

    @Test
    void dtoPackagesNeverGainForbiddenComponents() throws IOException {
        Path root = Paths.get("target/classes/com/kiosq");
        List<Class<?>> classes = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                String str = p.toString().replace('\\', '/');
                if (str.endsWith(".class") && str.contains("/dto/") && !str.contains("$")) {
                    String cn = root.getParent().getParent().relativize(p).toString()
                            .replace('/', '.').replace('\\', '.');
                    cn = cn.substring(0, cn.length() - ".class".length());
                    try {
                        classes.add(Class.forName(cn));
                    } catch (ClassNotFoundException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }
        assertThat(classes).isNotEmpty();
        for (Class<?> c : classes) {
            if (!c.isRecord()) {
                continue;
            }
            String simple = c.getSimpleName();
            boolean request = c.getPackageName().startsWith("com.kiosq.admin") || simple.endsWith("Request") || simple.equals("ProfileUpdate")
                    || simple.equals("ValidatedProduct");
            for (RecordComponent rc : c.getRecordComponents()) {
                String n = rc.getName();
                String l = n.toLowerCase(Locale.ROOT);
                String where = simple + "." + n;
                if (request) {
                    continue;
                }
                assertThat(l).as(where).isNotEqualTo("passwordhash");
                assertThat(l).as(where).doesNotContain("password");
                assertThat(l).as(where).isNotEqualTo("accesstokenhash");
                assertThat(l).as(where).isNotEqualTo("paymentreference");
                assertThat(ALWAYS_FORBIDDEN).as(where).doesNotContain(l);
                if (l.startsWith("pin")) {
                    boolean ok = simple.equals("SellerOrderDetail") && l.equals("pinlocked");
                    assertThat(ok).as(where).isTrue();
                }
                if (l.equals("deliverypin")) {
                    assertThat(simple).as(where).isEqualTo("OrderView");
                }
                if (l.contains("floorprice")) {
                    assertThat(simple).as(where).isEqualTo("SellerProductView");
                }
                if (SELLER_ONLY_BANK.contains(l)) {
                    assertThat(simple).as(where).isIn("SellerProfile", "BankDetails");
                }
            }
        }
    }
}
