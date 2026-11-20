package com.kiosq.common;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.OptionalLong;

/** Type-strict reads of JSON fields. Nothing is coerced (a number is never a string). */
public final class StrictJson {

    private StrictJson() {
    }

    /** True for a Java null, a JSON null or a missing node. */
    public static boolean absent(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode();
    }

    /** The value only when the node is a JSON string. */
    public static Optional<String> text(JsonNode n) {
        return n != null && n.isTextual() ? Optional.of(n.textValue()) : Optional.empty();
    }

    /** The value only when the node is an integral number that fits in a long. */
    public static OptionalLong integer(JsonNode n) {
        return n != null && n.isIntegralNumber() && n.canConvertToLong()
                ? OptionalLong.of(n.longValue()) : OptionalLong.empty();
    }

    /** The value only when the node is a JSON boolean. */
    public static Optional<Boolean> bool(JsonNode n) {
        return n != null && n.isBoolean() ? Optional.of(n.booleanValue()) : Optional.empty();
    }
}
