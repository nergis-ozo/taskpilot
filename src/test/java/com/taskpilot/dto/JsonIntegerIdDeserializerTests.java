package com.taskpilot.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/** The deserializer on its own, with an optional id field as other request bodies may have. */
class JsonIntegerIdDeserializerTests {

    record Body(@JsonDeserialize(using = JsonIntegerIdDeserializer.class) Long referenceId) {
    }

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"7", "-7", "0", "9223372036854775807"})
    void jsonIntegerIsReadExactly(String id) {
        assertThat(read("{\"referenceId\":" + id + "}").referenceId()).isEqualTo(Long.parseLong(id));
    }

    @Test
    void nullAndMissingStayNullForBeanValidation() {
        assertThat(read("{\"referenceId\":null}").referenceId()).isNull();
        assertThat(read("{}").referenceId()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "7.0", "7e0", "\"7\"", "\"07\"", "\"\"", "true", "{}", "[]", "[7]"})
    void everythingButAJsonIntegerIsRejectedWithTheFieldPath(String id) {
        assertThatThrownBy(() -> read("{\"referenceId\":" + id + "}"))
                .isInstanceOf(MismatchedInputException.class)
                .satisfies(e -> assertThat(((MismatchedInputException) e).getPath())
                        .extracting(reference -> reference.getPropertyName())
                        .containsExactly("referenceId"));
    }

    /** Unchanged: a number beyond the long range stays a parsing error. */
    @Test
    void numberBeyondTheLongRangeIsAParsingError() {
        assertThatThrownBy(() -> read("{\"referenceId\":9223372036854775808}"))
                .isInstanceOf(StreamReadException.class)
                .isNotInstanceOf(MismatchedInputException.class);
    }

    private Body read(String json) {
        return jsonMapper.readValue(json, Body.class);
    }
}
