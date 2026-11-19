package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * .env.example lists every environment variable name and no values. No Docker needed.
 * **Validates: Requirements 15.7, 15.8**
 */
class EnvExampleTest {

    /** Provided by the host (Render), not a project secret or setting. */
    private static final Set<String> HOST_PROVIDED = Set.of("PORT");

    private static final Path ENV_EXAMPLE = Path.of(".env.example");
    private static final Path PROPERTIES = Path.of("src/main/resources/application.properties");

    private static List<String> assignments() throws IOException {
        return Files.readAllLines(ENV_EXAMPLE).stream()
                .map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
    }

    @Test
    void everyEnvironmentVariableUsedByTheAppIsListed() throws IOException {
        Set<String> used = new TreeSet<>();
        Matcher m = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]*)").matcher(Files.readString(PROPERTIES));
        while (m.find()) {
            used.add(m.group(1));
        }
        used.removeAll(HOST_PROVIDED);
        used.add("PIN_ENCRYPTION_KEY");
        Set<String> listed = new TreeSet<>();
        assignments().forEach(l -> listed.add(l.substring(0, l.indexOf('='))));
        assertThat(listed).containsAll(used);
        assertThat(used).isNotEmpty();
    }

    @Test
    void noVariableHasAValue() throws IOException {
        List<String> lines = assignments();
        assertThat(lines).isNotEmpty();
        for (String line : lines) {
            assertThat(line).as(line).matches("[A-Z][A-Z0-9_]*=");
        }
    }

    @Test
    void realEnvFileIsIgnoredByGit() throws IOException {
        String ignore = Files.readString(Path.of("../../.gitignore"));
        assertThat(ignore.lines().map(String::trim)).contains(".env");
    }
}
