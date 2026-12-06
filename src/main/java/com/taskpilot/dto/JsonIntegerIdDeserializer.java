package com.taskpilot.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Reads an id in a request body only from a JSON integer. Decimals such as
 * {@code 1.5} or {@code 7.0}, strings such as {@code "7"} and every other
 * token are rejected instead of being converted, so a client can never refer to
 * a different resource than it wrote. JSON {@code null} is left to Bean
 * Validation. Apply it per field with
 * {@code @JsonDeserialize(using = JsonIntegerIdDeserializer.class)}; path and
 * query parameters are not affected.
 */
public final class JsonIntegerIdDeserializer extends StdDeserializer<Long> {

    public JsonIntegerIdDeserializer() {
        super(Long.class);
    }

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
            return parser.getLongValue();
        }
        return (Long) context.handleUnexpectedToken(Long.class, parser);
    }
}
