package com.taskpilot.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Uses the same configuration as the other full-application tests, so it runs
 * in their cached context. It checks that the test-only probe controller is
 * not part of the application and that exactly one exception handler is active.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TestOnlyControllerIsolationTests {

    @Autowired
    private ApplicationContext context;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void testOnlyProbeControllerIsNotRegistered() {
        assertThat(context.getBeanNamesForType(GlobalExceptionHandlerTests.ProbeController.class)).isEmpty();
        assertThat(handlerMapping.getHandlerMethods().keySet())
                .noneMatch(mapping -> mapping.getPatternValues().stream()
                        .anyMatch(pattern -> pattern.startsWith("/test-probe")));
    }

    @Test
    void globalExceptionHandlerIsTheOnlyExceptionHandler() {
        assertThat(context.getBeanNamesForType(ResponseEntityExceptionHandler.class))
                .containsExactly(context.getBeanNamesForType(GlobalExceptionHandler.class));
        assertThat(context.getBeanNamesForType(GlobalExceptionHandler.class)).hasSize(1);
    }
}
