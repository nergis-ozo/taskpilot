package com.taskpilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Mapper-level smoke test for the strict deserialization configured in
 * application.yml. It uses the auto-configured {@link JsonMapper} bean and
 * does not enable any feature itself. HTTP-level and business-rule
 * verification (e.g. BR-3a) is covered in later implementation steps.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class JacksonStrictModeTests {

    record Probe(String name) {
    }

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void deserializesJsonWithOnlyRecognizedProperties() {
        Probe probe = jsonMapper.readValue("{\"name\":\"a\"}", Probe.class);

        assertThat(probe.name()).isEqualTo("a");
    }

    @Test
    void rejectsUnknownProperty() {
        assertThatThrownBy(() -> jsonMapper.readValue("{\"name\":\"a\",\"extra\":1}", Probe.class))
                .isInstanceOfSatisfying(UnrecognizedPropertyException.class,
                        exception -> assertThat(exception.getPropertyName()).isEqualTo("extra"));
    }

    @Test
    void rejectsUnknownStatusPropertyWithNullValue() {
        assertThatThrownBy(() -> jsonMapper.readValue("{\"name\":\"a\",\"status\":null}", Probe.class))
                .isInstanceOfSatisfying(UnrecognizedPropertyException.class,
                        exception -> assertThat(exception.getPropertyName()).isEqualTo("status"));
    }
}
