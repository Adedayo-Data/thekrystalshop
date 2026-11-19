package com.kiosq.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.kiosq.audit.repository.AuditEntryRepository;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;

/**
 * Structural tests that need no database or Docker. They read the main source tree.
 *
 * <p>Validates: Requirements 1.11, 3.8, 7.5, 7.6, 16.17
 */
class OrderStateAndAuditStructureTest {

    private static final Path MAIN_JAVA = Path.of("src/main/java");
    private static final Path MAIN_SQL = Path.of("src/main/resources");
    private static final List<String> ALLOWED = List.of("order/entity/Order.java", "order/service/OrderStateMachine.java");

    private static List<Path> files(Path root, String suffix) throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(p -> p.toString().endsWith(suffix)).toList();
        }
    }

    private static boolean allowed(Path p) {
        String normalized = p.toString().replace('\\', '/');
        return ALLOWED.stream().anyMatch(normalized::endsWith);
    }

    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
    }

    @Test
    void onlyOrderAndStateMachineCallChangeState() throws IOException {
        Pattern call = Pattern.compile("\\bchangeState\\s*\\(");
        List<String> offenders = new ArrayList<>();
        for (Path p : files(MAIN_JAVA, ".java")) {
            if (!allowed(p) && call.matcher(stripComments(Files.readString(p))).find()) {
                offenders.add(p.toString());
            }
        }
        assertThat(offenders).as("files calling changeState").isEmpty();

        // The state machine really is the caller (guards against a scan that silently finds nothing).
        Path machine = MAIN_JAVA.resolve("com/kiosq/order/service/OrderStateMachine.java");
        assertThat(call.matcher(stripComments(Files.readString(machine))).find()).isTrue();
    }

    @Test
    void noBulkUpdateOfOrderStateInJavaOrSql() throws IOException {
        // JPQL "UPDATE Order o SET o.state", native "UPDATE orders SET state", also state in a later SET column.
        Pattern update = Pattern.compile("update\\s+(orders?)\\b[^;\"]*?\\bstate\\b", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        List<String> offenders = new ArrayList<>();
        for (Path p : files(MAIN_JAVA, ".java")) {
            // Join Java string concatenation so a query split across literals is still seen.
            String src = stripComments(Files.readString(p)).replaceAll("\"\\s*\\+\\s*\"", "");
            if (!allowed(p) && update.matcher(src).find()) {
                offenders.add(p.toString());
            }
        }
        for (Path p : files(MAIN_SQL, ".sql")) {
            String src = Files.readString(p).replaceAll("--[^\\n]*", "");
            if (update.matcher(src).find()) {
                offenders.add(p.toString());
            }
        }
        assertThat(offenders).as("bulk updates of orders.state").isEmpty();
    }

    @Test
    void auditRepositoryHasNoUpdateOrDeleteMethod() {
        assertThat(CrudRepository.class.isAssignableFrom(AuditEntryRepository.class)).isFalse();
        assertThat(AuditEntryRepository.class.getInterfaces())
                .allSatisfy(i -> assertThat(i.getSimpleName()).isEqualTo("Repository"));

        List<Method> methods = new ArrayList<>(List.of(AuditEntryRepository.class.getMethods()));
        assertThat(methods).isNotEmpty();
        for (Method m : methods) {
            String name = m.getName().toLowerCase(Locale.ROOT);
            assertThat(name).as("method " + m.getName())
                    .doesNotStartWith("save").doesNotStartWith("update").doesNotStartWith("delete")
                    .doesNotStartWith("remove").doesNotContain("truncate");
            Query q = m.getAnnotation(Query.class);
            if (q != null) {
                String sql = q.value().trim().toLowerCase(Locale.ROOT);
                assertThat(sql).as("query of " + m.getName()).startsWith("insert")
                        .doesNotContain("update ").doesNotContain("delete ");
            }
        }
    }
}
