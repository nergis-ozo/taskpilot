package com.taskpilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.User;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.TaskRepository;
import com.taskpilot.repository.UserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end User API tests over HTTP against MySQL 8.4 in a container. Every
 * test starts from empty tables; see {@link TestDatabaseCleaner}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class UserApiIntegrationTests {

    /** Synthetic sensitive value: allowed in a successful response, never in an error or a log. */
    private static final String SECRET_EMAIL = "canary-7q4z-secret@example.com";

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    private static final Duration CLOCK_WAIT_LIMIT = Duration.ofSeconds(1);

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

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private TaskRepository taskRepository;

    private RestTestClient client;

    private int outputStart;

    @BeforeEach
    void setUp(CapturedOutput output) {
        TestDatabaseCleaner.deleteAllRows(mysqlContainer, dataSource);
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        outputStart = output.getAll().length();
    }

    @AfterEach
    void sensitiveValuesAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart))
                .doesNotContainIgnoringCase(SECRET_EMAIL)
                .doesNotContain("Duplicate entry");
    }

    /** E1 */
    @Test
    void createStoresTheUserExactlyAsSubmitted() {
        Response created = send(HttpMethod.POST, "/api/v1/users", body(" Ana ", "Ana.Mixed@Example.COM"));

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        long id = ((Number) created.json().get("id")).longValue();
        assertThat(created.location()).isEqualTo("/api/v1/users/" + id);
        assertThat(created.json())
                .containsEntry("name", " Ana ")
                .containsEntry("email", "Ana.Mixed@Example.COM");
        assertThat(jdbc.queryForObject("SELECT CONCAT(name, '|', email) FROM users WHERE id = ?", String.class, id))
                .isEqualTo(" Ana |Ana.Mixed@Example.COM");

        Instant createdAt = Instant.parse((String) created.json().get("createdAt"));
        assertThat((String) created.json().get("createdAt")).endsWith("Z");
        assertThat(created.json().get("updatedAt")).isEqualTo(created.json().get("createdAt"));
        assertThat(storedTimestamp("created_at", id)).isEqualTo(createdAt);
    }

    /** E2, E3, E4: exact, upper-case and mixed-case duplicates. */
    @ParameterizedTest
    @ValueSource(strings = {SECRET_EMAIL, "CANARY-7Q4Z-SECRET@EXAMPLE.COM", "Canary-7q4z-Secret@Example.com"})
    void duplicateEmailIsRejectedAndTheFirstUserIsUnchanged(String duplicate) {
        long anaId = createUser("Ana", SECRET_EMAIL);

        Response response = send(HttpMethod.POST, "/api/v1/users", body("Other", duplicate));

        assertSafeProblem(response, HttpStatus.CONFLICT, "Email already in use");
        assertThat(userCount()).isEqualTo(1);
        assertThat(storedEmail(anaId)).isEqualTo(SECRET_EMAIL);
    }

    /** E10: the column collation is also accent-insensitive (approved U1). */
    @Test
    void emailDifferingOnlyInAccentsIsRejected() {
        long joseId = createUser("Jose", "jose@example.com");

        Response response = send(HttpMethod.POST, "/api/v1/users", body("José", "josé@example.com"));

        assertSafeProblem(response, HttpStatus.CONFLICT, "Email already in use");
        assertThat(userCount()).isEqualTo(1);
        assertThat(storedEmail(joseId)).isEqualTo("jose@example.com");
    }

    /** E5 */
    @Test
    void updateToAnotherUsersEmailIsRejectedAndTheUserIsUnchanged() {
        createUser("Ana", SECRET_EMAIL);
        long bobId = createUser("Bob", "bob@example.com");

        Response response = send(HttpMethod.PUT, "/api/v1/users/" + bobId,
                body("Bobby", SECRET_EMAIL.toUpperCase(java.util.Locale.ROOT)));

        assertSafeProblem(response, HttpStatus.CONFLICT, "Email already in use");
        assertThat(jdbc.queryForObject("SELECT CONCAT(name, '|', email) FROM users WHERE id = ?", String.class, bobId))
                .isEqualTo("Bob|bob@example.com");
    }

    /** E6, and updatedAt moves forward on a real persisted change. */
    @Test
    void updateOfTheUsersOwnEmailInAnotherCaseIsStoredAndAdvancesUpdatedAt() {
        long anaId = createUser("Ana", "ana@x.com");
        Instant createdAt = storedTimestamp("created_at", anaId);
        Instant updatedBefore = storedTimestamp("updated_at", anaId);
        waitUntilClockPasses(updatedBefore);

        Response response = send(HttpMethod.PUT, "/api/v1/users/" + anaId, body("Ana", "Ana@X.com"));

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.json()).containsEntry("email", "Ana@X.com");
        assertThat(storedEmail(anaId)).isEqualTo("Ana@X.com");
        Instant updatedAfter = storedTimestamp("updated_at", anaId);
        assertThat(updatedAfter).isAfter(updatedBefore);
        assertThat(storedTimestamp("created_at", anaId)).isEqualTo(createdAt);
        assertThat(Instant.parse((String) response.json().get("updatedAt"))).isEqualTo(updatedAfter);
        assertThat(Instant.parse((String) response.json().get("createdAt"))).isEqualTo(createdAt);
    }

    @Test
    void userLifecycleCreateReadUpdateDelete() {
        long id = createUser("Ana", "ana@example.com");

        Response read = send(HttpMethod.GET, "/api/v1/users/" + id, null);
        assertThat(read.status()).isEqualTo(HttpStatus.OK);
        assertThat(read.json()).containsEntry("id", (int) id).containsEntry("name", "Ana");

        Response updated = send(HttpMethod.PUT, "/api/v1/users/" + id, body("Ana Maria", "ana@example.com"));
        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("name", "Ana Maria");

        Response deleted = send(HttpMethod.DELETE, "/api/v1/users/" + id, null);
        assertThat(deleted.status()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(deleted.body()).isNullOrEmpty();
        assertThat(userCount()).isZero();

        assertSafeProblem(send(HttpMethod.GET, "/api/v1/users/" + id, null),
                HttpStatus.NOT_FOUND, "User with id " + id + " not found");
    }

    @Test
    void unknownUserReturns404ForReadUpdateAndDelete() {
        assertSafeProblem(send(HttpMethod.GET, "/api/v1/users/999999", null),
                HttpStatus.NOT_FOUND, "User with id 999999 not found");
        assertSafeProblem(send(HttpMethod.PUT, "/api/v1/users/999999", body("Ana", SECRET_EMAIL)),
                HttpStatus.NOT_FOUND, "User with id 999999 not found");
        assertSafeProblem(send(HttpMethod.DELETE, "/api/v1/users/999999", null),
                HttpStatus.NOT_FOUND, "User with id 999999 not found");
        assertThat(userCount()).isZero();
    }

    @Test
    void deletingAProjectOwnerIsRejectedAndTheUserIsKept() {
        long anaId = createUser("Ana", "ana@example.com");
        User ana = userRepository.findById(anaId).orElseThrow();
        long projectId = projectRepository.save(new Project("Apollo", null, ana)).getId();

        Response response = send(HttpMethod.DELETE, "/api/v1/users/" + anaId, null);

        assertSafeProblem(response, HttpStatus.CONFLICT, "User cannot be deleted because it owns projects");
        assertThat(userCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT owner_id FROM projects WHERE id = ?", Long.class, projectId))
                .isEqualTo(anaId);
    }

    @Test
    void deletingATaskAssigneeIsRejectedAndTheUserIsKept() {
        long ownerId = createUser("Owner", "owner@example.com");
        long anaId = createUser("Ana", "ana@example.com");
        Project project = projectRepository.save(
                new Project("Apollo", null, userRepository.findById(ownerId).orElseThrow()));
        long taskId = taskRepository.save(
                new Task("Launch", null, project, userRepository.findById(anaId).orElseThrow())).getId();

        Response response = send(HttpMethod.DELETE, "/api/v1/users/" + anaId, null);

        assertSafeProblem(response, HttpStatus.CONFLICT, "User cannot be deleted because it is assigned to tasks");
        assertThat(userCount()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM projects WHERE id = ?", Long.class, project.getId()))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT CONCAT(project_id, '|', assignee_id) FROM tasks WHERE id = ?",
                String.class, taskId)).isEqualTo(project.getId() + "|" + anaId);
    }

    @Test
    void invalidRequestIsRejectedWithoutEchoingTheValueOrStoringAnything() {
        Response response = send(HttpMethod.POST, "/api/v1/users", body("Ana", SECRET_EMAIL.replace("@", " at ")));

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(userCount()).isZero();
    }

    @Test
    void unknownFieldIsRejectedAndNothingIsStored() {
        Response response = send(HttpMethod.POST, "/api/v1/users",
                "{\"id\":42,\"name\":\"Ana\",\"email\":\"" + SECRET_EMAIL + "\"}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(userCount()).isZero();
    }

    @Test
    void listUsesTheDefaultPageSizeAndSortsById() {
        List<Long> ids = insertUsersInReverseEmailOrder(105);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/users", null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 105).containsEntry("totalPages", 6);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 20));
    }

    @Test
    void listCapsThePageSizeAt100() {
        List<Long> ids = insertUsersInReverseEmailOrder(105);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/users?size=1000", null).json();

        assertThat(page).containsEntry("size", 100).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 100));
    }

    @Test
    void listNormalizesNegativePageAndNonpositiveSize() {
        List<Long> ids = insertUsersInReverseEmailOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/users?page=-1&size=0", null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20).containsEntry("totalElements", 25);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 20));
    }

    @Test
    void listPastTheLastPageIsEmptyWithCorrectTotals() {
        insertUsersInReverseEmailOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/users?page=10&size=20", null).json();

        assertThat(page).containsEntry("page", 10).containsEntry("size", 20)
                .containsEntry("totalElements", 25).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).isEmpty();
    }

    @Test
    void listIgnoresClientSorting() {
        List<Long> ids = insertUsersInReverseEmailOrder(25);

        Map<String, Object> page =
                send(HttpMethod.GET, "/api/v1/users?page=1&size=10&sort=email,asc&sort=id,desc", null).json();

        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(10, 20));
    }

    /** F1: the last page whose offset the database accepts is served; one beyond is a 400. */
    @Test
    void listServesTheLargestSupportedOffsetAsAnEmptyPage() {
        insertUsersInReverseEmailOrder(3);

        Response largestWithSize100 = send(HttpMethod.GET, "/api/v1/users?page=21474836&size=100", null);
        Response largestWithDefaultSize = send(HttpMethod.GET, "/api/v1/users?page=107374182", null);

        assertThat(largestWithSize100.status()).isEqualTo(HttpStatus.OK);
        assertThat(largestWithSize100.json()).containsEntry("page", 21474836).containsEntry("size", 100)
                .containsEntry("totalElements", 3).containsEntry("totalPages", 1);
        assertThat(contentIds(largestWithSize100.json())).isEmpty();
        assertThat(largestWithDefaultSize.status()).isEqualTo(HttpStatus.OK);
        assertThat(largestWithDefaultSize.json()).containsEntry("page", 107374182).containsEntry("size", 20);
        assertThat(contentIds(largestWithDefaultSize.json())).isEmpty();
    }

    /** S1/T4: the largest offset of all, Integer.MAX_VALUE itself, is still served. */
    @Test
    void listServesTheMaximumOffsetAsAnEmptyPage() {
        insertUsersInReverseEmailOrder(3);

        Response response = send(HttpMethod.GET, "/api/v1/users?page=2147483647&size=1", null);

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.json()).containsEntry("page", Integer.MAX_VALUE).containsEntry("size", 1)
                .containsEntry("totalElements", 3).containsEntry("totalPages", 3);
        assertThat(contentIds(response.json())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=21474837&size=100", "page=107374183", "page=2147483647", "page=2147483647&size=1000"})
    void listRejectsAnOffsetBeyondTheSupportedRange(String query) {
        insertUsersInReverseEmailOrder(3);

        Response response = send(HttpMethod.GET, "/api/v1/users?" + query, null);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "page", "message", "Invalid value")));
        assertThat(response.body()).doesNotContain(query.substring("page=".length()).split("&")[0]);
    }

    private long createUser(String name, String email) {
        Response response = send(HttpMethod.POST, "/api/v1/users", body(name, email));
        assertThat(response.status()).isEqualTo(HttpStatus.CREATED);
        return ((Number) response.json().get("id")).longValue();
    }

    /** Ids ascend while emails descend, so id order and email order differ. */
    private List<Long> insertUsersInReverseEmailOrder(int count) {
        Timestamp now = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
        List<Object[]> rows = new ArrayList<>();
        IntStream.range(0, count).forEach(i -> rows.add(new Object[] {
            "User " + i, String.format("user-%03d@example.com", count - i), now, now}));
        jdbc.batchUpdate("INSERT INTO users (name, email, created_at, updated_at) VALUES (?, ?, ?, ?)", rows);
        return jdbc.queryForList("SELECT id FROM users ORDER BY id", Long.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Long> contentIds(Map<String, Object> page) {
        return ((List<Map<String, Object>>) page.get("content")).stream()
                .map(user -> ((Number) user.get("id")).longValue())
                .toList();
    }

    private void assertSafeProblem(Response response, HttpStatus status, String detail) {
        assertThat(response.status()).isEqualTo(status);
        assertThat(response.contentType()).isNotNull();
        assertThat(response.contentType().equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.body())
                .doesNotContainIgnoringCase(SECRET_EMAIL)
                .doesNotContain("Duplicate entry", "uk_users_email", "fk_", "SQL", "Exception", "com.taskpilot",
                        "org.hibernate");
        assertThat(response.json()).containsEntry("status", status.value()).containsEntry("detail", detail);
    }

    private Response send(HttpMethod method, String path, String json) {
        var request = client.method(method).uri(path);
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json);
        }
        EntityExchangeResult<String> result = request.exchange().expectBody(String.class).returnResult();
        return new Response(HttpStatus.valueOf(result.getStatus().value()), result.getResponseHeaders(),
                result.getResponseBody(), jsonMapper);
    }

    private long userCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    private String storedEmail(long id) {
        return jdbc.queryForObject("SELECT email FROM users WHERE id = ?", String.class, id);
    }

    /** Reads a DATETIME(6) column as UTC text, independent of the JVM and session time zones. */
    private Instant storedTimestamp(String column, long id) {
        String text = jdbc.queryForObject(
                "SELECT DATE_FORMAT(" + column + ", '%Y-%m-%dT%H:%i:%s.%fZ') FROM users WHERE id = ?", String.class, id);
        return Instant.parse(text);
    }

    /** Bounded: fails instead of hanging if the clock does not move past the instant within one second. */
    private static void waitUntilClockPasses(Instant instant) {
        long deadline = System.nanoTime() + CLOCK_WAIT_LIMIT.toNanos();
        while (!Instant.now().truncatedTo(ChronoUnit.MICROS).isAfter(instant)) {
            if (System.nanoTime() - deadline > 0) {
                throw new AssertionError("Clock did not pass " + instant + " within " + CLOCK_WAIT_LIMIT);
            }
            Thread.onSpinWait();
        }
    }

    private static String body(String name, String email) {
        return "{\"name\":\"" + name + "\",\"email\":\"" + email + "\"}";
    }

    private record Response(HttpStatus status, HttpHeaders headers, String body, JsonMapper jsonMapper) {

        String location() {
            return headers.getFirst(HttpHeaders.LOCATION);
        }

        MediaType contentType() {
            return headers.getContentType();
        }

        Map<String, Object> json() {
            return jsonMapper.readValue(body, JSON_OBJECT);
        }
    }
}
