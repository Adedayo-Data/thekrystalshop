package com.kiosq.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * backend/render.yaml keeps secrets out of git and sets the JWT lifetimes. No Docker needed.
 * **Validates: Requirements 3.8**
 */
class RenderYamlTest {

    private static final Path RENDER_YAML = Path.of("../render.yaml");

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> envVars() throws IOException {
        try (Reader reader = Files.newBufferedReader(RENDER_YAML)) {
            Map<String, Object> root = new Yaml().load(reader);
            List<Map<String, Object>> services = (List<Map<String, Object>>) root.get("services");
            List<Map<String, Object>> vars = (List<Map<String, Object>>) services.get(0).get("envVars");
            Map<String, Map<String, Object>> byKey = new HashMap<>();
            vars.forEach(v -> byKey.put((String) v.get("key"), v));
            return byKey;
        }
    }

    @Test
    void adminAndCloudinaryEntriesAreSyncFalseWithNoValue() throws IOException {
        Map<String, Map<String, Object>> vars = envVars();
        for (String key : List.of("INITIAL_ADMIN_EMAIL", "INITIAL_ADMIN_PASSWORD", "CLOUDINARY_CLOUD_NAME")) {
            assertThat(vars).containsKey(key);
            assertThat(vars.get(key).get("sync")).as(key).isEqualTo(false);
            assertThat(vars.get(key)).as(key).doesNotContainKey("value");
        }
    }

    @Test
    void jwtLifetimesArePlainValues() throws IOException {
        Map<String, Map<String, Object>> vars = envVars();
        assertThat(vars.get("JWT_SELLER_TTL")).containsEntry("value", "PT24H").doesNotContainKey("sync");
        assertThat(vars.get("JWT_ADMIN_TTL")).containsEntry("value", "PT8H").doesNotContainKey("sync");
    }
}
