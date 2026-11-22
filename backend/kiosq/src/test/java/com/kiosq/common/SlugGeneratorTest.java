package com.kiosq.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SlugGeneratorTest {

    @Test
    void turnsStoreNamesIntoKebabCase() {
        assertThat(SlugGenerator.slugify("HydraGlow Essentials")).isEqualTo("hydraglow-essentials");
        assertThat(SlugGenerator.slugify("  Ada's   Fabrics & More!! ")).isEqualTo("ada-s-fabrics-more");
        assertThat(SlugGenerator.slugify("Café Ọlá")).isEqualTo("cafe-ola");
    }

    @Test
    void returnsEmptyWhenNothingUsableIsLeft() {
        assertThat(SlugGenerator.slugify("***")).isEmpty();
        assertThat(SlugGenerator.slugify(null)).isEmpty();
    }

    @Test
    void neverExceedsTheMaximumLengthOrEndsWithAHyphen() {
        String slug = SlugGenerator.slugify("a".repeat(59) + " bbbbbbbbbb");
        assertThat(slug.length()).isLessThanOrEqualTo(SlugGenerator.MAX_LENGTH);
        assertThat(slug).doesNotEndWith("-");
    }

    @Test
    void reservedWordsAreFlagged() {
        for (String word : new String[] {"admin", "app", "api", "login", "signup", "s", "p", "o"}) {
            assertThat(SlugGenerator.isReserved(word)).as(word).isTrue();
        }
        assertThat(SlugGenerator.isReserved("hydraglow-essentials")).isFalse();
    }
}
