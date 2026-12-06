package com.taskpilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * E7: eight simultaneous requests create users with case variants of one
 * email. Exactly one may succeed; the others must get 409, never 500.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class UserEmailConcurrencyTests {

    private static final List<String> EMAIL_VARIANTS = List.of(
            "race-canary-7q4z@example.com", "RACE-CANARY-7Q4Z@EXAMPLE.COM", "Race-Canary-7q4z@Example.com",
            "race-CANARY-7q4z@example.com", "rAce-canary-7q4z@example.COM", "race-canary-7Q4Z@Example.Com",
            "RACE-canary-7q4z@example.com", "race-canary-7q4z@EXAMPLE.com");

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final long GATE_TIMEOUT_SECONDS = 10;
    private static final long RESULT_TIMEOUT_SECONDS = 30;

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private MySQLContainer mysqlContainer;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper jsonMapper;

    private int outputStart;

    @BeforeEach
    void setUp(CapturedOutput output) {
        TestDatabaseCleaner.deleteAllRows(mysqlContainer, dataSource);
        outputStart = output.getAll().length();
    }

    @AfterEach
    void emailsAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart))
                .doesNotContainIgnoringCase("race-canary-7q4z")
                .doesNotContain("Duplicate entry");
    }

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void concurrentEquivalentEmailsCreateExactlyOneUser() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(EMAIL_VARIANTS.size());
        CountDownLatch ready = new CountDownLatch(EMAIL_VARIANTS.size());
        CountDownLatch start = new CountDownLatch(1);
        List<HttpResponse<String>> responses = new ArrayList<>();
        boolean poolTerminated;
        try (HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(REQUEST_TIMEOUT)
                .build()) {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (String email : EMAIL_VARIANTS) {
                HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/users"))
                        .timeout(REQUEST_TIMEOUT)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Racer\",\"email\":\"" + email + "\"}"))
                        .build();
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("start gate was not opened");
                    }
                    return http.send(request, HttpResponse.BodyHandlers.ofString());
                }));
            }
            assertThat(ready.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("all requests ready").isTrue();
            start.countDown();
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
            poolTerminated = pool.awaitTermination(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }
        assertThat(poolTerminated).as("pool terminated").isTrue();

        List<Integer> statuses = responses.stream().map(HttpResponse::statusCode).toList();
        assertThat(statuses).as("all eight requests completed").hasSize(EMAIL_VARIANTS.size());
        assertThat(statuses).as("no server error").noneMatch(status -> status >= 500);
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(statuses).filteredOn(status -> status == 409).hasSize(EMAIL_VARIANTS.size() - 1);
        responses.stream().filter(response -> response.statusCode() == 409).forEach(this::assertSafeEmailConflict);

        // Responses keep the submission order, so the winner's index identifies the exact email it sent.
        int winner = statuses.indexOf(201);
        String winningEmail = EMAIL_VARIANTS.get(winner);
        Map<String, Object> created = json(responses.get(winner).body());
        long id = ((Number) created.get("id")).longValue();
        assertThat(created).containsEntry("name", "Racer").containsEntry("email", winningEmail);
        assertThat(responses.get(winner).headers().firstValue("Location")).hasValue("/api/v1/users/" + id);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT CONCAT(id, '|', email) FROM users", String.class))
                .isEqualTo(id + "|" + winningEmail);
    }

    private void assertSafeEmailConflict(HttpResponse<String> response) {
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(contentType -> assertThat(
                MediaType.parseMediaType(contentType).equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON))
                .isTrue());
        assertThat(response.body())
                .doesNotContainIgnoringCase("race-canary-7q4z")
                .doesNotContain("Duplicate entry", "uk_users_email", "SQL", "Exception", "com.taskpilot");
        assertThat(json(response.body()))
                .containsEntry("status", 409)
                .containsEntry("title", "Conflict")
                .containsEntry("detail", "Email already in use")
                .containsEntry("instance", "/api/v1/users");
    }

    private Map<String, Object> json(String body) {
        return jsonMapper.readValue(body, JSON_OBJECT);
    }
}
