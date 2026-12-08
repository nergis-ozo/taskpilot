package com.taskpilot.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.User;
import com.taskpilot.repository.UserRepository;
import java.util.Locale;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * E9 end to end, deterministically: the application's email pre-checks are
 * bypassed through a repository spy, so every duplicate reaches the real MySQL
 * unique constraint {@code uk_users_email}. Nothing else is stubbed; the
 * constraint violation itself comes from the database.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class UserEmailConstraintFallbackTests {

    /** Synthetic sensitive value: never in an error response or a log. */
    private static final String SECRET_EMAIL = "fallback-canary-7q4z@example.com";

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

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

    @MockitoSpyBean
    private UserRepository userRepository;

    private RestTestClient client;

    private int outputStart;

    @BeforeEach
    void setUp(CapturedOutput output) {
        TestDatabaseCleaner.deleteAllRows(mysqlContainer, dataSource);
        Mockito.reset(userRepository);
        doReturn(false).when(userRepository).existsByEmail(anyString());
        doReturn(false).when(userRepository).existsByEmailAndIdNot(anyString(), anyLong());
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        outputStart = output.getAll().length();
    }

    @AfterEach
    void emailsAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart))
                .doesNotContainIgnoringCase(SECRET_EMAIL)
                .doesNotContain("Duplicate entry");
    }

    @Test
    void createDuplicateIsRejectedByTheDatabaseConstraint() {
        long anaId = createUser("Ana", SECRET_EMAIL);
        Mockito.clearInvocations(userRepository);
        String duplicate = SECRET_EMAIL.toUpperCase(Locale.ROOT);

        EntityExchangeResult<String> response = send(HttpMethod.POST, "/api/v1/users", body("Other", duplicate));

        assertSafeEmailConflict(response, "/api/v1/users");
        // The bypassed pre-check answered false, so only the flushed insert can have produced the 409.
        InOrder order = Mockito.inOrder(userRepository);
        order.verify(userRepository).existsByEmail(duplicate);
        order.verify(userRepository, times(1)).saveAndFlush(any(User.class));
        verifyNoMoreInteractions(userRepository);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT CONCAT(name, '|', email) FROM users WHERE id = ?", String.class, anaId))
                .isEqualTo("Ana|" + SECRET_EMAIL);
    }

    @Test
    void updateToAnotherUsersEmailIsRejectedByTheDatabaseConstraint() {
        long anaId = createUser("Ana", SECRET_EMAIL);
        long bobId = createUser("Bob", "bob@example.com");
        Mockito.clearInvocations(userRepository);

        EntityExchangeResult<String> response = send(HttpMethod.PUT, "/api/v1/users/" + bobId,
                body("Bobby", "Fallback-Canary-7q4z@Example.com"));

        assertSafeEmailConflict(response, "/api/v1/users/" + bobId);
        verify(userRepository).existsByEmailAndIdNot("Fallback-Canary-7q4z@Example.com", bobId);
        verify(userRepository).saveAndFlush(any(User.class));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT CONCAT(name, '|', email) FROM users WHERE id = ?", String.class, bobId))
                .isEqualTo("Bob|bob@example.com");
        assertThat(jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, anaId))
                .isEqualTo(SECRET_EMAIL);
    }

    private void assertSafeEmailConflict(EntityExchangeResult<String> response, String path) {
        assertThat(response.getStatus().value()).isEqualTo(HttpStatus.CONFLICT.value());
        MediaType contentType = response.getResponseHeaders().getContentType();
        assertThat(contentType).isNotNull();
        assertThat(contentType.equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        String body = response.getResponseBody();
        assertThat(body)
                .doesNotContainIgnoringCase(SECRET_EMAIL)
                .doesNotContain("Duplicate entry", "uk_users_email", "SQL", "Exception", "com.taskpilot",
                        "org.hibernate", "insert into", "update users");
        assertThat(jsonMapper.readValue(body, JSON_OBJECT))
                .containsEntry("status", 409)
                .containsEntry("title", "Conflict")
                .containsEntry("detail", "Email already in use")
                .containsEntry("instance", path)
                .doesNotContainKey("errors");
    }

    private long createUser(String name, String email) {
        EntityExchangeResult<String> response = send(HttpMethod.POST, "/api/v1/users", body(name, email));
        assertThat(response.getStatus().value()).isEqualTo(HttpStatus.CREATED.value());
        return ((Number) jsonMapper.readValue(response.getResponseBody(), JSON_OBJECT).get("id")).longValue();
    }

    private EntityExchangeResult<String> send(HttpMethod method, String path, String json) {
        return client.method(method).uri(path)
                .contentType(MediaType.APPLICATION_JSON).body(json)
                .exchange().expectBody(String.class).returnResult();
    }

    private static String body(String name, String email) {
        return "{\"name\":\"" + name + "\",\"email\":\"" + email + "\"}";
    }
}
