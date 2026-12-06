package com.taskpilot.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/**
 * D4, R4: a status in a request body is accepted only as a JSON string that equals
 * a constant name exactly. Uses a plain mapper, so the result does not depend on
 * any global Jackson setting.
 */
class TaskStatusDtoDeserializerTests {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @ParameterizedTest
    @EnumSource(TaskStatusDto.class)
    void exactConstantNameIsAccepted(TaskStatusDto status) {
        assertThat(read("{\"status\":\"" + status.name() + "\"}").status()).isEqualTo(status);
    }

    /** JSON null and a missing value are left to {@code @NotNull}. */
    @Test
    void nullAndMissingStayNullForBeanValidation() {
        assertThat(read("{\"status\":null}").status()).isNull();
        assertThat(read("{}").status()).isNull();
    }

    /**
     * Jackson 3.1.8 accepts 1, 0, "1" and " TODO" by default (recorded before this
     * deserializer existed); all of them are rejected, with the field path and the
     * enum type that the exception handler uses for its message.
     */
    @ParameterizedTest
    @ValueSource(strings = {
        "1", "0", "-1", "\"1\"", "\"0\"", "1.0", "\"todo\"", "\"Todo\"", "\"in_progress\"", "\" TODO\"",
        "\"TODO \"", "\"IN PROGRESS\"", "\"\"", "\"FOO\"", "true", "{}", "[]", "[\"TODO\"]"})
    void everythingButAnExactConstantNameIsRejected(String value) {
        assertThatThrownBy(() -> read("{\"status\":" + value + "}"))
                .isInstanceOfSatisfying(MismatchedInputException.class, e -> {
                    assertThat(e.getTargetType()).isEqualTo(TaskStatusDto.class);
                    assertThat(e.getPath()).extracting(reference -> reference.getPropertyName())
                            .containsExactly("status");
                });
    }

    /** Serialization is unchanged: the constant name. */
    @Test
    void statusIsWrittenAsItsName() {
        assertThat(jsonMapper.writeValueAsString(new TaskStatusRequest(TaskStatusDto.IN_PROGRESS)))
                .isEqualTo("{\"status\":\"IN_PROGRESS\"}");
    }

    private TaskStatusRequest read(String json) {
        return jsonMapper.readValue(json, TaskStatusRequest.class);
    }
}
