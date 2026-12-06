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
 * End-to-end Project API tests over HTTP against MySQL 8.4 in a container. Every
 * test starts from empty tables; see {@link TestDatabaseCleaner}. The context
 * settings match {@code UserApiIntegrationTests}, so both share one context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ProjectApiIntegrationTests {

    /** Synthetic sensitive value: allowed in a successful response, never in an error or a log. */
    private static final String SECRET_TEXT = "canary-p7x3-secret";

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
        assertThat(output.getAll().substring(outputStart)).doesNotContain(SECRET_TEXT);
    }

    @Test
    void createStoresTheProjectExactlyAsSubmittedWithItsOwner() {
        long anaId = createUser("Ana");

        Response created = send(HttpMethod.POST, "/api/v1/projects", body(" Apollo ", "", anaId));

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        long id = id(created);
        assertThat(created.location()).isEqualTo("/api/v1/projects/" + id);
        assertThat(created.json())
                .containsEntry("name", " Apollo ")
                .containsEntry("description", "")
                .containsEntry("owner", Map.of("id", (int) anaId, "name", "Ana"));
        assertThat(created.json().keySet())
                .containsExactlyInAnyOrder("id", "name", "description", "owner", "createdAt", "updatedAt");
        assertThat(storedRow(id)).isEqualTo(" Apollo ||" + anaId);
        assertThat((String) created.json().get("createdAt")).endsWith("Z");
        assertThat(created.json().get("updatedAt")).isEqualTo(created.json().get("createdAt"));
        assertThat(storedCreatedAt(id)).isEqualTo(Instant.parse((String) created.json().get("createdAt")));
    }

    @Test
    void createWithoutDescriptionStoresNull() {
        long anaId = createUser("Ana");

        Response created = send(HttpMethod.POST, "/api/v1/projects", "{\"name\":\"Apollo\",\"ownerId\":" + anaId + "}");

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.json()).containsEntry("description", null);
        assertThat(jdbc.queryForObject("SELECT description IS NULL FROM projects WHERE id = ?", Boolean.class, id(created)))
                .isTrue();
    }

    @Test
    void lifecycleCreateReadUpdateDelete() {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        long id = createProject("Apollo", "Moon", anaId);

        Response read = send(HttpMethod.GET, "/api/v1/projects/" + id, null);
        assertThat(read.status()).isEqualTo(HttpStatus.OK);
        assertThat(read.json()).containsEntry("name", "Apollo").containsEntry("description", "Moon")
                .containsEntry("owner", Map.of("id", (int) anaId, "name", "Ana"));

        Response updated = send(HttpMethod.PUT, "/api/v1/projects/" + id, body("Apollo 11", "Landing", bobId));
        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("id", (int) id).containsEntry("name", "Apollo 11")
                .containsEntry("description", "Landing").containsEntry("owner", Map.of("id", (int) bobId, "name", "Bob"));
        assertThat(storedRow(id)).isEqualTo("Apollo 11|Landing|" + bobId);
        assertThat(Instant.parse((String) updated.json().get("updatedAt")))
                .isAfterOrEqualTo(Instant.parse((String) updated.json().get("createdAt")));

        Response deleted = send(HttpMethod.DELETE, "/api/v1/projects/" + id, null);
        assertThat(deleted.status()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(deleted.body()).isNullOrEmpty();
        assertThat(projectCount()).isZero();
        assertSafeProblem(send(HttpMethod.GET, "/api/v1/projects/" + id, null),
                HttpStatus.NOT_FOUND, "Project with id " + id + " not found");
        assertThat(userCount()).isEqualTo(2);
    }

    /** BR-4: the owner can be changed to any existing user; the change is persisted and visible on read. */
    @Test
    void ownerReassignmentIsPersisted() {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        long id = createProject("Apollo", "Moon", anaId);

        Response updated = send(HttpMethod.PUT, "/api/v1/projects/" + id, body("Apollo", "Moon", bobId));

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("id", (int) id)
                .containsEntry("owner", Map.of("id", (int) bobId, "name", "Bob"));
        assertThat(jdbc.queryForObject("SELECT owner_id FROM projects WHERE id = ?", Long.class, id)).isEqualTo(bobId);
        assertThat(send(HttpMethod.GET, "/api/v1/projects/" + id, null).json())
                .containsEntry("owner", Map.of("id", (int) bobId, "name", "Bob"));
    }

    /** D2: PUT is a full replacement; a missing description clears the stored one. */
    @Test
    void updateWithoutDescriptionClearsIt() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", "Moon", anaId);

        Response updated = send(HttpMethod.PUT, "/api/v1/projects/" + id, "{\"name\":\"Apollo\",\"ownerId\":" + anaId + "}");

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("description", null);
        assertThat(jdbc.queryForObject("SELECT description IS NULL FROM projects WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    /** R5, D4: an empty description replaces the stored one as an empty string, not as NULL. */
    @Test
    void updateWithEmptyDescriptionStoresAnEmptyString() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", "Moon", anaId);

        Response updated = send(HttpMethod.PUT, "/api/v1/projects/" + id, body("Apollo", "", anaId));

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("description", "");
        assertThat(storedDescription(id)).isEqualTo("''");
    }

    /** R5, D2: an explicit null description clears the stored one to SQL NULL. */
    @Test
    void updateWithExplicitNullDescriptionStoresNull() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", "Moon", anaId);

        Response updated = send(HttpMethod.PUT, "/api/v1/projects/" + id, body("Apollo", null, anaId));

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("description", null);
        assertThat(storedDescription(id)).isEqualTo("NULL");
    }

    /** BR-13: an unknown owner is a 404 and nothing is stored. */
    @Test
    void createWithUnknownOwnerReturns404AndStoresNothing() {
        long missing = createUser("Gone");
        userRepository.deleteById(missing);

        Response response = send(HttpMethod.POST, "/api/v1/projects", body(SECRET_TEXT, SECRET_TEXT, missing));

        assertSafeProblem(response, HttpStatus.NOT_FOUND, "User with id " + missing + " not found");
        assertThat(projectCount()).isZero();
    }

    @Test
    void updateWithUnknownOwnerReturns404AndKeepsTheProject() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", "Moon", anaId);

        Response response = send(HttpMethod.PUT, "/api/v1/projects/" + id, body(SECRET_TEXT, SECRET_TEXT, 999_999L));

        assertSafeProblem(response, HttpStatus.NOT_FOUND, "User with id 999999 not found");
        assertThat(storedRow(id)).isEqualTo("Apollo|Moon|" + anaId);
    }

    /** R1: a decimal or textual owner id is rejected, even when it would convert to an existing user. */
    @ParameterizedTest
    @ValueSource(strings = {"%d.5", "%d.0", "\"%d\""})
    void ownerIdThatIsNotAJsonIntegerChangesNothing(String ownerIdPattern) {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        long id = createProject("Apollo", "Moon", anaId);
        String ownerId = String.format(ownerIdPattern, bobId);

        Response create = send(HttpMethod.POST, "/api/v1/projects", "{\"name\":\"Other\",\"ownerId\":" + ownerId + "}");
        Response update = send(HttpMethod.PUT, "/api/v1/projects/" + id,
                "{\"name\":\"Renamed\",\"description\":null,\"ownerId\":" + ownerId + "}");

        for (Response response : List.of(create, update)) {
            assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(response.json().get("errors"))
                    .isEqualTo(List.of(Map.of("field", "ownerId", "message", "Invalid value")));
        }
        assertThat(projectCount()).isEqualTo(1);
        assertThat(storedRow(id)).isEqualTo("Apollo|Moon|" + anaId);
    }

    @Test
    void unknownProjectReturns404ForEveryOperation() {
        long anaId = createUser("Ana");

        assertSafeProblem(send(HttpMethod.GET, "/api/v1/projects/999999", null),
                HttpStatus.NOT_FOUND, "Project with id 999999 not found");
        assertSafeProblem(send(HttpMethod.PUT, "/api/v1/projects/999999", body("Apollo", null, anaId)),
                HttpStatus.NOT_FOUND, "Project with id 999999 not found");
        assertSafeProblem(send(HttpMethod.DELETE, "/api/v1/projects/999999", null),
                HttpStatus.NOT_FOUND, "Project with id 999999 not found");
        assertThat(projectCount()).isZero();
    }

    /** BR-7: a project with tasks cannot be deleted; project and task rows stay. */
    @Test
    void deleteOfProjectWithTasksReturns409AndKeepsEverything() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", "Moon", anaId);
        Project project = projectRepository.findById(id).orElseThrow();
        long taskId = taskRepository.save(new Task("Launch", null, project, null)).getId();

        Response response = send(HttpMethod.DELETE, "/api/v1/projects/" + id, null);

        assertSafeProblem(response, HttpStatus.CONFLICT, "Project cannot be deleted because it contains tasks");
        assertThat(storedRow(id)).isEqualTo("Apollo|Moon|" + anaId);
        assertThat(jdbc.queryForObject("SELECT project_id FROM tasks WHERE id = ?", Long.class, taskId)).isEqualTo(id);
    }

    /** The existing user rule still holds: the owner of a project cannot be deleted. */
    @Test
    void ownerOfAProjectCannotBeDeleted() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", null, anaId);

        Response response = send(HttpMethod.DELETE, "/api/v1/users/" + anaId, null);

        assertSafeProblem(response, HttpStatus.CONFLICT, "User cannot be deleted because it owns projects");
        assertThat(userCount()).isEqualTo(1);
        assertThat(storedRow(id)).isEqualTo("Apollo||" + anaId);
    }

    @Test
    void invalidProjectIsRejectedAndNothingIsStoredOrChanged() {
        long anaId = createUser("Ana");
        long id = createProject("Apollo", "Moon", anaId);

        Response create = send(HttpMethod.POST, "/api/v1/projects", body("", SECRET_TEXT, anaId));
        Response update = send(HttpMethod.PUT, "/api/v1/projects/" + id, body("n".repeat(151), SECRET_TEXT, anaId));

        assertSafeProblem(create, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(create.json().get("errors")).isEqualTo(List.of(Map.of("field", "name", "message", "must not be blank")));
        assertSafeProblem(update, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(update.json().get("errors"))
                .isEqualTo(List.of(Map.of("field", "name", "message", "size must be between 0 and 150")));
        assertThat(projectCount()).isEqualTo(1);
        assertThat(storedRow(id)).isEqualTo("Apollo|Moon|" + anaId);
    }

    @Test
    void longestAllowedValuesAreStored() {
        long anaId = createUser("Ana");

        Response created = send(HttpMethod.POST, "/api/v1/projects", body("n".repeat(150), "d".repeat(2000), anaId));

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        assertThat(storedRow(id(created))).isEqualTo("n".repeat(150) + "|" + "d".repeat(2000) + "|" + anaId);
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "owner", "createdAt"})
    void unknownFieldIsRejectedAndNothingIsStored(String field) {
        long anaId = createUser("Ana");

        Response response = send(HttpMethod.POST, "/api/v1/projects",
                "{\"name\":\"Apollo\",\"ownerId\":" + anaId + ",\"" + field + "\":{\"id\":1}}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", field, "message", "Unknown field")));
        assertThat(projectCount()).isZero();
    }

    @Test
    void listReturnsEachProjectWithItsOwnOwner() {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        createProject("Apollo", null, anaId);
        createProject("Gemini", "Orbit", bobId);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/projects", null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 2).containsEntry("totalPages", 1);
        assertThat(content(page)).extracting(project -> project.get("owner")).containsExactly(
                Map.of("id", (int) anaId, "name", "Ana"), Map.of("id", (int) bobId, "name", "Bob"));
    }

    @Test
    void listUsesDefaultPageSizeAndAscendingIds() {
        List<Long> ids = insertProjectsInReverseNameOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/projects", null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 25).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 20));
    }

    @Test
    void listCapsTheSizeAt100() {
        List<Long> ids = insertProjectsInReverseNameOrder(105);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/projects?size=1000", null).json();

        assertThat(page).containsEntry("size", 100).containsEntry("totalElements", 105).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 100));
    }

    @Test
    void listNormalizesNegativePageAndNonPositiveSize() {
        List<Long> ids = insertProjectsInReverseNameOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/projects?page=-1&size=0", null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 20));
    }

    @Test
    void listBeyondTheLastPageIsEmptyWithCorrectTotals() {
        insertProjectsInReverseNameOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, "/api/v1/projects?page=10", null).json();

        assertThat(page).containsEntry("page", 10).containsEntry("totalElements", 25).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).isEmpty();
    }

    @Test
    void listIgnoresClientSorting() {
        List<Long> ids = insertProjectsInReverseNameOrder(25);

        Map<String, Object> page =
                send(HttpMethod.GET, "/api/v1/projects?page=1&size=10&sort=name,asc&sort=id,desc", null).json();

        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(10, 20));
    }

    @Test
    void listServesTheMaximumOffsetAsAnEmptyPage() {
        insertProjectsInReverseNameOrder(3);

        Response response = send(HttpMethod.GET, "/api/v1/projects?page=2147483647&size=1", null);

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.json()).containsEntry("page", Integer.MAX_VALUE).containsEntry("size", 1)
                .containsEntry("totalElements", 3).containsEntry("totalPages", 3);
        assertThat(contentIds(response.json())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=21474837&size=100", "page=2147483647"})
    void listRejectsAnOffsetBeyondTheSupportedRange(String query) {
        Response response = send(HttpMethod.GET, "/api/v1/projects?" + query, null);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "page", "message", "Invalid value")));
    }

    private long createUser(String name) {
        return userRepository.save(new User(name, name.toLowerCase() + "@example.com")).getId();
    }

    private long createProject(String name, String description, long ownerId) {
        Response response = send(HttpMethod.POST, "/api/v1/projects", body(name, description, ownerId));
        assertThat(response.status()).isEqualTo(HttpStatus.CREATED);
        return id(response);
    }

    /** One owner; ids ascend while names descend, so id order and name order differ. */
    private List<Long> insertProjectsInReverseNameOrder(int count) {
        long ownerId = createUser("Owner");
        Timestamp now = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
        List<Object[]> rows = new ArrayList<>();
        IntStream.range(0, count).forEach(i -> rows.add(new Object[] {
            String.format("Project %03d", count - i), ownerId, now, now}));
        jdbc.batchUpdate("INSERT INTO projects (name, owner_id, created_at, updated_at) VALUES (?, ?, ?, ?)", rows);
        return jdbc.queryForList("SELECT id FROM projects ORDER BY id", Long.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> content(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("content");
    }

    private static List<Long> contentIds(Map<String, Object> page) {
        return content(page).stream().map(project -> ((Number) project.get("id")).longValue()).toList();
    }

    private void assertSafeProblem(Response response, HttpStatus status, String detail) {
        assertThat(response.status()).isEqualTo(status);
        assertThat(response.contentType()).isNotNull();
        assertThat(response.contentType().equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.body())
                .doesNotContain(SECRET_TEXT, "fk_", "SQL", "Exception", "com.taskpilot", "org.hibernate", "insert into");
        assertThat(response.json())
                .containsEntry("status", status.value())
                .containsEntry("title", status.getReasonPhrase())
                .containsEntry("detail", detail)
                .containsEntry("instance", response.path().split("\\?")[0]);
    }

    private Response send(HttpMethod method, String path, String json) {
        var request = client.method(method).uri(path);
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json);
        }
        EntityExchangeResult<String> result = request.exchange().expectBody(String.class).returnResult();
        return new Response(path, HttpStatus.valueOf(result.getStatus().value()), result.getResponseHeaders(),
                result.getResponseBody(), jsonMapper);
    }

    private static long id(Response response) {
        return ((Number) response.json().get("id")).longValue();
    }

    /** name|description|owner_id, with a null description as an empty string. */
    private String storedRow(long id) {
        return jdbc.queryForObject(
                "SELECT CONCAT(name, '|', COALESCE(description, ''), '|', owner_id) FROM projects WHERE id = ?",
                String.class, id);
    }

    /** The stored description as SQL sees it: {@code NULL}, or the text in single quotes, so '' and NULL differ. */
    private String storedDescription(long id) {
        return jdbc.queryForObject(
                "SELECT IF(description IS NULL, 'NULL', CONCAT('''', description, '''')) FROM projects WHERE id = ?",
                String.class, id);
    }

    /** Reads a DATETIME(6) column as UTC text, independent of the JVM and session time zones. */
    private Instant storedCreatedAt(long id) {
        return Instant.parse(jdbc.queryForObject(
                "SELECT DATE_FORMAT(created_at, '%Y-%m-%dT%H:%i:%s.%fZ') FROM projects WHERE id = ?", String.class, id));
    }

    private long projectCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM projects", Long.class);
    }

    private long userCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    private static String body(String name, String description, long ownerId) {
        String descriptionJson = description == null ? "null" : "\"" + description + "\"";
        return "{\"name\":\"" + name + "\",\"description\":" + descriptionJson + ",\"ownerId\":" + ownerId + "}";
    }

    private record Response(String path, HttpStatus status, HttpHeaders headers, String body, JsonMapper jsonMapper) {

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
