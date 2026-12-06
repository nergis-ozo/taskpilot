package com.taskpilot.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.User;
import com.taskpilot.repository.UserRepository;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
 * End-to-end Task API tests over HTTP against MySQL 8.4 in a container. Every
 * test starts from empty tables; see {@link TestDatabaseCleaner}. The context
 * settings match the other API integration tests, so all share one context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class TaskApiIntegrationTests {

    /** Synthetic sensitive value: allowed in a successful response, never in an error or a log. */
    private static final String SECRET_TEXT = "canary-t8q4-secret";

    private static final String STATUS_VALUES = "must be one of: TODO, IN_PROGRESS, DONE";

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

    private RestTestClient client;

    private int outputStart;

    private long ownerId;
    private long projectId;

    @BeforeEach
    void setUp(CapturedOutput output) {
        TestDatabaseCleaner.deleteAllRows(mysqlContainer, dataSource);
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        outputStart = output.getAll().length();
        ownerId = createUser("Owner");
        projectId = createProject("Apollo");
    }

    @AfterEach
    void sensitiveValuesAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart)).doesNotContain(SECRET_TEXT);
    }

    // ---- create ----------------------------------------------------------------------------------------------

    /** BR-3, T1: a new task is TODO; the values are stored exactly as submitted. */
    @Test
    void createStoresATodoTaskExactlyAsSubmittedWithItsAssignee() {
        long anaId = createUser("Ana");

        Response created = send(HttpMethod.POST, tasksOf(projectId), body(" Launch ", "", anaId));

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        long id = id(created);
        assertThat(created.location()).isEqualTo("/api/v1/tasks/" + id);
        assertThat(created.json().keySet()).containsExactlyInAnyOrder(
                "id", "title", "description", "status", "project", "assignee", "createdAt", "updatedAt");
        assertThat(created.json())
                .containsEntry("title", " Launch ")
                .containsEntry("description", "")
                .containsEntry("status", "TODO")
                .containsEntry("project", Map.of("id", (int) projectId, "name", "Apollo"))
                .containsEntry("assignee", Map.of("id", (int) anaId, "name", "Ana"));
        assertThat(storedRow(id)).isEqualTo(" Launch ||TODO|" + projectId + "|" + anaId);
        assertThat(storedDescription(id)).isEqualTo("''");
        assertThat((String) created.json().get("createdAt")).endsWith("Z");
        assertThat(created.json().get("updatedAt")).isEqualTo(created.json().get("createdAt"));
        assertThat(storedCreatedAt(id)).isEqualTo(Instant.parse((String) created.json().get("createdAt")));
    }

    /** BR-5: omitted or null assignee and description are stored as NULL. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"title\":\"Launch\"}", "{\"title\":\"Launch\",\"description\":null,\"assigneeId\":null}"})
    void createWithoutAssigneeStoresAnUnassignedTask(String json) {
        Response created = send(HttpMethod.POST, tasksOf(projectId), json);

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.json()).containsEntry("assignee", null).containsEntry("description", null)
                .containsEntry("status", "TODO");
        assertThat(jdbc.queryForObject("SELECT assignee_id IS NULL AND description IS NULL FROM tasks WHERE id = ?",
                Boolean.class, id(created))).isTrue();
        assertThat(storedDescription(id(created))).isEqualTo("NULL");
    }

    @Test
    void longestAllowedValuesAreStored() {
        Response created = send(HttpMethod.POST, tasksOf(projectId),
                "{\"title\":\"" + "t".repeat(200) + "\",\"description\":\"" + "d".repeat(5000) + "\"}");

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        assertThat(storedRow(id(created))).isEqualTo("t".repeat(200) + "|" + "d".repeat(5000) + "|TODO|" + projectId + "|");
    }

    /** BR-3a, T2–T7: any status in create, including null, is rejected and nothing is stored. */
    @ParameterizedTest
    @ValueSource(strings = {"\"status\":\"TODO\"", "\"status\":\"IN_PROGRESS\"", "\"status\":\"DONE\"",
        "\"status\":null", "\"status\":\"FOO\"", "\"STATUS\":\"DONE\""})
    void createWithAStatusIsRejectedAndStoresNothing(String statusField) {
        Response response = send(HttpMethod.POST, tasksOf(projectId), "{\"title\":\"Launch\"," + statusField + "}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        String field = statusField.substring(1, statusField.indexOf('"', 1));
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", field, "message", "Unknown field")));
        assertThat(taskCount()).isZero();
    }

    /** T8: the body is rejected before the project is looked up. */
    @Test
    void createWithAStatusInAnUnknownProjectIsRejectedAs400() {
        Response response = send(HttpMethod.POST, tasksOf(999_999L), "{\"title\":\"Launch\",\"status\":\"DONE\"}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "status", "message", "Unknown field")));
        assertThat(taskCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"projectId", "project", "id"})
    void createWithAProjectOrIdFieldIsRejectedAndStoresNothing(String field) {
        long otherProjectId = createProject("Gemini");

        Response response = send(HttpMethod.POST, tasksOf(projectId),
                "{\"title\":\"Launch\",\"" + field + "\":" + otherProjectId + "}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", field, "message", "Unknown field")));
        assertThat(taskCount()).isZero();
    }

    /** BR-1, BR-13: an unknown project is a 404, checked before the assignee; nothing is stored. */
    @Test
    void createInAnUnknownProjectReturns404AndStoresNothing() {
        Response response = send(HttpMethod.POST, tasksOf(999_999L), body(SECRET_TEXT, SECRET_TEXT, 999_998L));

        assertSafeProblem(response, HttpStatus.NOT_FOUND, "Project with id 999999 not found");
        assertThat(taskCount()).isZero();
    }

    @Test
    void createWithAnUnknownAssigneeReturns404AndStoresNothing() {
        long missing = createUser("Gone");
        userRepository.deleteById(missing);

        Response response = send(HttpMethod.POST, tasksOf(projectId), body(SECRET_TEXT, SECRET_TEXT, missing));

        assertSafeProblem(response, HttpStatus.NOT_FOUND, "User with id " + missing + " not found");
        assertThat(taskCount()).isZero();
    }

    @Test
    void invalidTaskIsRejectedAndNothingIsStoredOrChanged() {
        long id = createTask("Launch", "Countdown", null);

        Response create = send(HttpMethod.POST, tasksOf(projectId), "{\"title\":\"\",\"description\":\"" + SECRET_TEXT + "\"}");
        Response update = send(HttpMethod.PUT, "/api/v1/tasks/" + id,
                "{\"title\":\"" + "t".repeat(201) + "\",\"description\":\"" + SECRET_TEXT + "\"}");

        assertSafeProblem(create, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(create.json().get("errors")).isEqualTo(List.of(Map.of("field", "title", "message", "must not be blank")));
        assertSafeProblem(update, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(update.json().get("errors"))
                .isEqualTo(List.of(Map.of("field", "title", "message", "size must be between 0 and 200")));
        assertThat(taskCount()).isEqualTo(1);
        assertThat(storedRow(id)).isEqualTo("Launch|Countdown|TODO|" + projectId + "|");
    }

    // ---- lifecycle and read ----------------------------------------------------------------------------------

    @Test
    void lifecycleCreateReadUpdateChangeStatusDelete() {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        long id = createTask("Launch", "Countdown", anaId);

        Response read = send(HttpMethod.GET, "/api/v1/tasks/" + id, null);
        assertThat(read.status()).isEqualTo(HttpStatus.OK);
        assertThat(read.json()).containsEntry("title", "Launch").containsEntry("status", "TODO")
                .containsEntry("assignee", Map.of("id", (int) anaId, "name", "Ana"));

        Response updated = send(HttpMethod.PUT, "/api/v1/tasks/" + id, body("Landing", "Eagle", bobId));
        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("id", (int) id).containsEntry("title", "Landing")
                .containsEntry("status", "TODO").containsEntry("assignee", Map.of("id", (int) bobId, "name", "Bob"));
        assertThat(storedRow(id)).isEqualTo("Landing|Eagle|TODO|" + projectId + "|" + bobId);
        assertResponseMatchesStoredTask(updated, id);

        Response changed = send(HttpMethod.PATCH, "/api/v1/tasks/" + id + "/status", "{\"status\":\"IN_PROGRESS\"}");
        assertThat(changed.status()).isEqualTo(HttpStatus.OK);
        assertThat(changed.json()).containsEntry("status", "IN_PROGRESS").containsEntry("title", "Landing");
        assertThat(storedRow(id)).isEqualTo("Landing|Eagle|IN_PROGRESS|" + projectId + "|" + bobId);
        assertResponseMatchesStoredTask(changed, id);

        Response deleted = send(HttpMethod.DELETE, "/api/v1/tasks/" + id, null);
        assertThat(deleted.status()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(deleted.body()).isNullOrEmpty();
        assertThat(taskCount()).isZero();
        assertSafeProblem(send(HttpMethod.GET, "/api/v1/tasks/" + id, null),
                HttpStatus.NOT_FOUND, "Task with id " + id + " not found");
        assertThat(userCount()).isEqualTo(3);
        assertThat(projectCount()).isEqualTo(1);
    }

    /** F10: an unassigned task is read with a null assignee. */
    @Test
    void readingAnUnassignedTaskReturnsANullAssignee() {
        long id = createTask("Launch", null, null);

        Response read = send(HttpMethod.GET, "/api/v1/tasks/" + id, null);

        assertThat(read.status()).isEqualTo(HttpStatus.OK);
        assertThat(read.json()).containsEntry("assignee", null)
                .containsEntry("project", Map.of("id", (int) projectId, "name", "Apollo"));
    }

    @Test
    void unknownTaskReturns404ForEveryOperation() {
        assertSafeProblem(send(HttpMethod.GET, "/api/v1/tasks/999999", null),
                HttpStatus.NOT_FOUND, "Task with id 999999 not found");
        assertSafeProblem(send(HttpMethod.PUT, "/api/v1/tasks/999999", body("Launch", null, 999_998L)),
                HttpStatus.NOT_FOUND, "Task with id 999999 not found");
        assertSafeProblem(send(HttpMethod.PATCH, "/api/v1/tasks/999999/status", "{\"status\":\"DONE\"}"),
                HttpStatus.NOT_FOUND, "Task with id 999999 not found");
        assertSafeProblem(send(HttpMethod.DELETE, "/api/v1/tasks/999999", null),
                HttpStatus.NOT_FOUND, "Task with id 999999 not found");
    }

    /** There is no global task listing. */
    @Test
    void globalTaskCollectionDoesNotExist() {
        createTask("Launch", null, null);

        assertSafeProblem(send(HttpMethod.GET, "/api/v1/tasks", null), HttpStatus.NOT_FOUND, "Resource not found");
    }

    // ---- update ----------------------------------------------------------------------------------------------

    /** BR-5: reassignment is persisted and visible on read; created_at and the status stay. */
    @Test
    void reassignmentIsPersisted() {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        long id = createTask("Launch", "Countdown", anaId);
        Instant createdAt = storedCreatedAt(id);

        Response updated = send(HttpMethod.PUT, "/api/v1/tasks/" + id, body("Launch", "Countdown", bobId));

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(jdbc.queryForObject("SELECT assignee_id FROM tasks WHERE id = ?", Long.class, id)).isEqualTo(bobId);
        assertThat(send(HttpMethod.GET, "/api/v1/tasks/" + id, null).json())
                .containsEntry("assignee", Map.of("id", (int) bobId, "name", "Bob"));
        assertThat(storedCreatedAt(id)).isEqualTo(createdAt);
        assertThat(Instant.parse((String) updated.json().get("updatedAt"))).isAfterOrEqualTo(createdAt);
        assertResponseMatchesStoredTask(updated, id);
    }

    /** D3: PUT is a full replacement; an omitted or null assignee unassigns and the description is cleared. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"title\":\"Launch\"}", "{\"title\":\"Launch\",\"description\":null,\"assigneeId\":null}"})
    void updateWithoutAssigneeUnassignsAndClearsTheDescription(String json) {
        long anaId = createUser("Ana");
        long id = createTask("Launch", "Countdown", anaId);

        Response updated = send(HttpMethod.PUT, "/api/v1/tasks/" + id, json);

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("assignee", null).containsEntry("description", null);
        assertThat(jdbc.queryForObject("SELECT assignee_id IS NULL AND description IS NULL FROM tasks WHERE id = ?",
                Boolean.class, id)).isTrue();
        assertThat(storedDescription(id)).isEqualTo("NULL");
        assertThat(userCount()).isEqualTo(2);
        assertResponseMatchesStoredTask(updated, id);
    }

    /** R3: an empty description replaces the old one as an empty string, not as NULL, and is returned as "". */
    @Test
    void updateWithAnEmptyDescriptionStoresAnEmptyStringNotNull() {
        long id = createTask("Launch", "Countdown", null);

        Response updated = send(HttpMethod.PUT, "/api/v1/tasks/" + id, body("Launch", "", null));

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("description", "");
        assertThat(storedDescription(id)).isEqualTo("''");
        assertThat(storedRow(id)).isEqualTo("Launch||TODO|" + projectId + "|");
        assertResponseMatchesStoredTask(updated, id);
    }

    /** R3: an empty description on create is stored as an empty string; omitted and null are NULL (see above). */
    @Test
    void createWithAnEmptyDescriptionStoresAnEmptyStringNotNull() {
        Response created = send(HttpMethod.POST, tasksOf(projectId), "{\"title\":\"Launch\",\"description\":\"\"}");

        assertThat(created.status()).isEqualTo(HttpStatus.CREATED);
        assertThat(storedDescription(id(created))).isEqualTo("''");
        assertResponseMatchesStoredTask(created, id(created));
    }

    /** R8 (T-F8): assigning an unassigned task to an existing user is persisted; the other fields are replaced. */
    @Test
    void assigningAnUnassignedTaskIsPersisted() {
        long anaId = createUser("Ana");
        long id = createTask("Launch", "Countdown", null);
        Instant createdAt = storedCreatedAt(id);

        Response updated = send(HttpMethod.PUT, "/api/v1/tasks/" + id, body("Launch", "Countdown", anaId));

        assertThat(updated.status()).isEqualTo(HttpStatus.OK);
        assertThat(updated.json()).containsEntry("assignee", Map.of("id", (int) anaId, "name", "Ana"));
        assertThat(storedRow(id)).isEqualTo("Launch|Countdown|TODO|" + projectId + "|" + anaId);
        assertThat(storedCreatedAt(id)).isEqualTo(createdAt);
        assertResponseMatchesStoredTask(updated, id);
    }

    /** BR-6, BR-10: status, project and id cannot be changed through PUT; the row stays as it was. */
    @ParameterizedTest
    @ValueSource(strings = {"status", "projectId", "project", "id"})
    void updateWithAStatusOrProjectFieldIsRejectedAndChangesNothing(String field) {
        long otherProjectId = createProject("Gemini");
        long id = createTask("Launch", "Countdown", null);
        String value = field.equals("status") ? "\"DONE\"" : String.valueOf(otherProjectId);

        Response response = send(HttpMethod.PUT, "/api/v1/tasks/" + id,
                "{\"title\":\"Renamed\",\"" + field + "\":" + value + "}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", field, "message", "Unknown field")));
        assertThat(storedRow(id)).isEqualTo("Launch|Countdown|TODO|" + projectId + "|");
    }

    @Test
    void updateWithAnUnknownAssigneeReturns404AndKeepsTheTask() {
        long anaId = createUser("Ana");
        long id = createTask("Launch", "Countdown", anaId);

        Response response = send(HttpMethod.PUT, "/api/v1/tasks/" + id, body(SECRET_TEXT, SECRET_TEXT, 999_998L));

        assertSafeProblem(response, HttpStatus.NOT_FOUND, "User with id 999998 not found");
        assertThat(storedRow(id)).isEqualTo("Launch|Countdown|TODO|" + projectId + "|" + anaId);
    }

    /** R1: a decimal or textual assignee id is rejected, even when it would convert to an existing user. */
    @ParameterizedTest
    @ValueSource(strings = {"%d.5", "%d.0", "\"%d\""})
    void assigneeIdThatIsNotAJsonIntegerChangesNothing(String assigneeIdPattern) {
        long anaId = createUser("Ana");
        long bobId = createUser("Bob");
        long id = createTask("Launch", "Countdown", anaId);
        String assigneeId = String.format(assigneeIdPattern, bobId);

        Response create = send(HttpMethod.POST, tasksOf(projectId), "{\"title\":\"Other\",\"assigneeId\":" + assigneeId + "}");
        Response update = send(HttpMethod.PUT, "/api/v1/tasks/" + id,
                "{\"title\":\"Renamed\",\"assigneeId\":" + assigneeId + "}");

        for (Response response : List.of(create, update)) {
            assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(response.json().get("errors"))
                    .isEqualTo(List.of(Map.of("field", "assigneeId", "message", "Invalid value")));
        }
        assertThat(taskCount()).isEqualTo(1);
        assertThat(storedRow(id)).isEqualTo("Launch|Countdown|TODO|" + projectId + "|" + anaId);
    }

    // ---- status changes --------------------------------------------------------------------------------------

    static Stream<Arguments> allTransitions() {
        List<String> statuses = List.of("TODO", "IN_PROGRESS", "DONE");
        return statuses.stream().flatMap(from -> statuses.stream().map(to -> Arguments.of(from, to)));
    }

    /** BR-6: every transition is persisted. D8: the same status writes nothing, so updated_at stays. */
    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("allTransitions")
    void everyStatusTransitionIsPersisted(String from, String to) {
        long id = createTask("Launch", null, null);
        // The update time is moved one second back, so a real change is always strictly later even when the
        // JVM clock does not advance between create and PATCH (it can repeat a value within one clock tick).
        jdbc.update("UPDATE tasks SET status = ?, updated_at = updated_at - INTERVAL 1 SECOND WHERE id = ?", from, id);
        Instant updatedBefore = storedUpdatedAt(id);

        Response response = send(HttpMethod.PATCH, "/api/v1/tasks/" + id + "/status", "{\"status\":\"" + to + "\"}");

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.json()).containsEntry("status", to).containsEntry("title", "Launch");
        assertThat(storedRow(id)).isEqualTo("Launch|<NULL>|" + to + "|" + projectId + "|");
        if (from.equals(to)) {
            assertThat(storedUpdatedAt(id)).isEqualTo(updatedBefore);
            assertThat(Instant.parse((String) response.json().get("updatedAt"))).isEqualTo(updatedBefore);
        } else {
            assertThat(storedUpdatedAt(id)).isAfter(updatedBefore);
        }
        assertResponseMatchesStoredTask(response, id);
    }

    /** R4: invalid status values in the body are 400 and change nothing. */
    @ParameterizedTest
    @ValueSource(strings = {"1", "\"1\"", "\"todo\"", "\" DONE\"", "\"FOO\"", "\"" + SECRET_TEXT + "\""})
    void invalidStatusIsRejectedAndChangesNothing(String status) {
        long id = createTask("Launch", null, null);
        Instant updatedBefore = storedUpdatedAt(id);

        Response response = send(HttpMethod.PATCH, "/api/v1/tasks/" + id + "/status", "{\"status\":" + status + "}");

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "status", "message", STATUS_VALUES)));
        assertThat(storedRow(id)).isEqualTo("Launch|<NULL>|TODO|" + projectId + "|");
        assertThat(storedUpdatedAt(id)).isEqualTo(updatedBefore);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":null}"})
    void missingOrNullStatusIsRejectedAndChangesNothing(String json) {
        long id = createTask("Launch", null, null);

        Response response = send(HttpMethod.PATCH, "/api/v1/tasks/" + id + "/status", json);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(response.json().get("errors"))
                .isEqualTo(List.of(Map.of("field", "status", "message", "must not be null")));
        assertThat(storedRow(id)).isEqualTo("Launch|<NULL>|TODO|" + projectId + "|");
    }

    // ---- filters (plan v3 §9.2) ------------------------------------------------------------------------------

    /** P1: T-a TODO→U1, T-b TODO unassigned, T-c DONE→U2, T-d IN_PROGRESS unassigned. P2: T-e TODO→U1. */
    private Fixture filterFixture() {
        long u1 = createUser("User 1");
        long u2 = createUser("User 2");
        long otherProject = createProject("Project 2");
        long a = createTask("T-a", null, u1);
        long b = createTask("T-b", null, null);
        long c = createTask("T-c", null, u2);
        long d = createTask("T-d", null, null);
        jdbc.update("UPDATE tasks SET status = 'DONE' WHERE id = ?", c);
        jdbc.update("UPDATE tasks SET status = 'IN_PROGRESS' WHERE id = ?", d);
        Response e = send(HttpMethod.POST, tasksOf(otherProject), body("T-e", null, u1));
        assertThat(e.status()).isEqualTo(HttpStatus.CREATED);
        return new Fixture(u1, u2, a, b, c, d);
    }

    @Test
    void f1WithoutFiltersListsAllTasksOfTheProjectIncludingUnassigned() {
        Fixture fixture = filterFixture();

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId), null).json();

        assertThat(contentIds(page)).containsExactly(fixture.a(), fixture.b(), fixture.c(), fixture.d());
        assertThat(page).containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 4).containsEntry("totalPages", 1);
        assertThat(content(page)).extracting(task -> task.get("assignee")).containsExactly(
                Map.of("id", (int) fixture.u1(), "name", "User 1"), null,
                Map.of("id", (int) fixture.u2(), "name", "User 2"), null);
    }

    @Test
    void f2StatusFilterIncludesUnassignedTasks() {
        Fixture fixture = filterFixture();

        assertThat(contentIds(send(HttpMethod.GET, tasksOf(projectId) + "?status=TODO", null).json()))
                .containsExactly(fixture.a(), fixture.b());
    }

    /** R8 (T-F2): F3 exactly as defined: IN_PROGRESS on P1 returns only T-d, which is unassigned. */
    @Test
    void f3StatusFilterReturnsOnlyTheUnassignedInProgressTask() {
        Fixture fixture = filterFixture();

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId) + "?status=IN_PROGRESS", null).json();

        assertThat(contentIds(page)).containsExactly(fixture.d());
        assertThat(content(page)).extracting(task -> task.get("assignee")).containsExactly((Object) null);
        assertThat(page).containsEntry("totalElements", 1).containsEntry("totalPages", 1);
    }

    @Test
    void f4AssigneeFilterIsLimitedToTheProject() {
        Fixture fixture = filterFixture();

        assertThat(contentIds(send(HttpMethod.GET, tasksOf(projectId) + "?assigneeId=" + fixture.u1(), null).json()))
                .containsExactly(fixture.a());
    }

    @Test
    void f5StatusAndAssigneeFiltersAreCombined() {
        Fixture fixture = filterFixture();

        assertThat(contentIds(send(HttpMethod.GET,
                tasksOf(projectId) + "?status=DONE&assigneeId=" + fixture.u2(), null).json()))
                .containsExactly(fixture.c());
        assertThat(contentIds(send(HttpMethod.GET,
                tasksOf(projectId) + "?status=DONE&assigneeId=" + fixture.u1(), null).json())).isEmpty();
    }

    /** F7, R3: an unknown positive assignee is an empty page, not an error. */
    @Test
    void f7UnknownAssigneeFilterReturnsAnEmptyPage() {
        filterFixture();

        Response response = send(HttpMethod.GET, tasksOf(projectId) + "?assigneeId=999999", null);

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.json()).containsEntry("totalElements", 0).containsEntry("totalPages", 0);
        assertThat(contentIds(response.json())).isEmpty();
    }

    @Test
    void f8CountIncludesUnassignedTasks() {
        Fixture fixture = filterFixture();

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId) + "?size=2", null).json();

        assertThat(contentIds(page)).containsExactly(fixture.a(), fixture.b());
        assertThat(page).containsEntry("size", 2).containsEntry("totalElements", 4).containsEntry("totalPages", 2);
    }

    /**
     * R1 (T-F1) over HTTP: each filtered request returns a full first page of a larger result, so the count query
     * runs. P1 gets two more tasks of User 1 (T-f TODO, T-g DONE); T-e of User 1 in P2 must never be counted.
     * Totals a count without its status, assignee or project condition would give: TODO 6/–/4, User 1 –/6/4,
     * TODO and User 1 3/3/3.
     */
    @Test
    void filteredPagingMetadataCountsOnlyMatchingTasksOfTheProject() {
        Fixture fixture = filterFixture();
        createTask("T-f", null, fixture.u1());
        long g = createTask("T-g", null, fixture.u1());
        jdbc.update("UPDATE tasks SET status = 'DONE' WHERE id = ?", g);

        for (String query : List.of("?status=TODO&size=1", "?assigneeId=" + fixture.u1() + "&size=1",
                "?status=TODO&assigneeId=" + fixture.u1() + "&size=1")) {
            Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId) + query, null).json();
            int expectedTotal = query.contains("&assigneeId") ? 2 : 3;

            assertThat(contentIds(page)).as(query).containsExactly(fixture.a());
            assertThat(page).as(query).containsEntry("page", 0).containsEntry("size", 1)
                    .containsEntry("totalElements", expectedTotal).containsEntry("totalPages", expectedTotal);
        }
    }

    /** F11, F13, R4, R7: invalid status filters are 400 with the allowed names and never echo the value. */
    @ParameterizedTest
    @ValueSource(strings = {"1", "todo", "foo", SECRET_TEXT})
    void invalidStatusFilterIsRejected(String status) {
        Response response = send(HttpMethod.GET, tasksOf(projectId) + "?status=" + status, null);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "status", "message", STATUS_VALUES)));
    }

    /** R7: non-numeric assignee and paging values are 400 and the rejected value appears in neither body nor log. */
    @ParameterizedTest
    @ValueSource(strings = {"assigneeId", "page", "size"})
    void nonNumericQueryValueIsRejectedWithoutEchoingIt(String parameter) {
        Response response = send(HttpMethod.GET, tasksOf(projectId) + "?" + parameter + "=" + SECRET_TEXT, null);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", parameter, "message", "Invalid value")));
    }

    /** R2: the query filter is converted by Spring, which trims spaces; " IN_PROGRESS " finds T-d. */
    @Test
    void statusFilterWithSurroundingSpacesIsTrimmed() {
        Fixture fixture = filterFixture();

        Response response = getEncoded(tasksOf(projectId) + "?status=%20IN_PROGRESS%20");

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(contentIds(response.json())).containsExactly(fixture.d());
        assertThat(response.json()).containsEntry("totalElements", 1);
    }

    /** R2, D6: an empty or blank status filter means no filter. */
    @ParameterizedTest
    @ValueSource(strings = {"?status=", "?status=%20", "?status=%20%20"})
    void emptyOrBlankStatusFilterMeansNoFilter(String query) {
        Fixture fixture = filterFixture();

        Response response = getEncoded(tasksOf(projectId) + query);

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(contentIds(response.json())).containsExactly(fixture.a(), fixture.b(), fixture.c(), fixture.d());
        assertThat(response.json()).containsEntry("totalElements", 4);
    }

    /** R2: trimming does not make other spellings valid; a padded lower-case value is still 400. */
    @ParameterizedTest
    @ValueSource(strings = {"?status=%20todo%20", "?status=IN%20PROGRESS", "?status=TODO%2CDONE"})
    void paddedOrMalformedStatusFilterIsRejected(String query) {
        Response response = getEncoded(tasksOf(projectId) + query);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "status", "message", STATUS_VALUES)));
    }

    /**
     * R2: the query conversion and the strict JSON body differ on purpose. The same padded value that the query
     * filter accepts is rejected in a PATCH body, and the task keeps its status.
     */
    @Test
    void paddedStatusIsTrimmedInTheQueryButRejectedInTheBody() {
        Fixture fixture = filterFixture();

        Response query = getEncoded(tasksOf(projectId) + "?status=%20IN_PROGRESS%20");
        Response body = send(HttpMethod.PATCH, "/api/v1/tasks/" + fixture.b() + "/status", "{\"status\":\" IN_PROGRESS \"}");

        assertThat(query.status()).isEqualTo(HttpStatus.OK);
        assertThat(contentIds(query.json())).containsExactly(fixture.d());
        assertSafeProblem(body, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(body.json().get("errors")).isEqualTo(List.of(Map.of("field", "status", "message", STATUS_VALUES)));
        assertThat(storedRow(fixture.b())).isEqualTo("T-b|<NULL>|TODO|" + projectId + "|");
    }

    /** D6: an empty filter value means no filter; D7: a non-positive assignee filter is 400. */
    @Test
    void emptyFiltersAreIgnoredAndNonPositiveAssigneeFilterIsRejected() {
        Fixture fixture = filterFixture();

        assertThat(contentIds(send(HttpMethod.GET, tasksOf(projectId) + "?status=&assigneeId=", null).json()))
                .containsExactly(fixture.a(), fixture.b(), fixture.c(), fixture.d());
        Response response = send(HttpMethod.GET, tasksOf(projectId) + "?assigneeId=0", null);
        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(response.json().get("errors"))
                .isEqualTo(List.of(Map.of("field", "assigneeId", "message", "must be greater than 0")));
    }

    /** F12, D5: listing the tasks of an unknown project is a 404. */
    @Test
    void f12ListOfAnUnknownProjectReturns404() {
        assertSafeProblem(send(HttpMethod.GET, tasksOf(999_999L), null),
                HttpStatus.NOT_FOUND, "Project with id 999999 not found");
    }

    @Test
    void listOfAProjectWithoutTasksIsAnEmptyPage() {
        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId), null).json();

        assertThat(page).containsEntry("totalElements", 0).containsEntry("totalPages", 0);
        assertThat(contentIds(page)).isEmpty();
    }

    // ---- pagination (BR-12) ----------------------------------------------------------------------------------

    @Test
    void listUsesDefaultPageSizeAndAscendingIds() {
        List<Long> ids = insertTasksInReverseTitleOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId), null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20)
                .containsEntry("totalElements", 25).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 20));
    }

    @Test
    void listCapsTheSizeAt100() {
        List<Long> ids = insertTasksInReverseTitleOrder(105);

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId) + "?size=1000", null).json();

        assertThat(page).containsEntry("size", 100).containsEntry("totalElements", 105).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 100));
    }

    @Test
    void listNormalizesNegativePageAndNonPositiveSize() {
        List<Long> ids = insertTasksInReverseTitleOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId) + "?page=-1&size=0", null).json();

        assertThat(page).containsEntry("page", 0).containsEntry("size", 20);
        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(0, 20));
    }

    @Test
    void listBeyondTheLastPageIsEmptyWithCorrectTotals() {
        insertTasksInReverseTitleOrder(25);

        Map<String, Object> page = send(HttpMethod.GET, tasksOf(projectId) + "?page=10", null).json();

        assertThat(page).containsEntry("page", 10).containsEntry("totalElements", 25).containsEntry("totalPages", 2);
        assertThat(contentIds(page)).isEmpty();
    }

    @Test
    void listIgnoresClientSorting() {
        List<Long> ids = insertTasksInReverseTitleOrder(25);

        Map<String, Object> page = send(HttpMethod.GET,
                tasksOf(projectId) + "?page=1&size=10&sort=title,asc&sort=id,desc", null).json();

        assertThat(contentIds(page)).containsExactlyElementsOf(ids.subList(10, 20));
    }

    @Test
    void listRejectsAnOffsetBeyondTheSupportedRange() {
        Response response = send(HttpMethod.GET, tasksOf(projectId) + "?page=21474837&size=100", null);

        assertSafeProblem(response, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(response.json().get("errors")).isEqualTo(List.of(Map.of("field", "page", "message", "Invalid value")));
        // R4: neither the rejected page nor the offset it would give (2147483700) is echoed.
        assertThat(response.body()).doesNotContain("21474837", "2147483700");
    }

    /** R4: the largest accepted offset (page 21474836 x 100 = 2147483600) is an empty page with correct totals. */
    @Test
    void listAcceptsTheLargestSupportedOffset() {
        insertTasksInReverseTitleOrder(3);

        Response response = send(HttpMethod.GET, tasksOf(projectId) + "?page=21474836&size=100", null);

        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(contentIds(response.json())).isEmpty();
        assertThat(response.json()).containsEntry("page", 21474836).containsEntry("size", 100)
                .containsEntry("totalElements", 3).containsEntry("totalPages", 1);
    }

    // ---- restricted deletes and referential integrity --------------------------------------------------------

    /** BR-7, BR-8 through the API: a project with tasks and an assigned user cannot be deleted until the task is. */
    @Test
    void projectAndAssigneeOfATaskBecomeDeletableOnlyAfterTheTaskIsDeleted() {
        long anaId = createUser("Ana");
        long id = createTask("Launch", null, anaId);

        assertSafeProblem(send(HttpMethod.DELETE, "/api/v1/projects/" + projectId, null),
                HttpStatus.CONFLICT, "Project cannot be deleted because it contains tasks");
        assertSafeProblem(send(HttpMethod.DELETE, "/api/v1/users/" + anaId, null),
                HttpStatus.CONFLICT, "User cannot be deleted because it is assigned to tasks");
        assertThat(storedRow(id)).isEqualTo("Launch|<NULL>|TODO|" + projectId + "|" + anaId);

        assertThat(send(HttpMethod.DELETE, "/api/v1/tasks/" + id, null).status()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(send(HttpMethod.DELETE, "/api/v1/projects/" + projectId, null).status())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(send(HttpMethod.DELETE, "/api/v1/users/" + anaId, null).status()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(projectCount()).isZero();
        assertThat(userCount()).isEqualTo(1);
    }

    @Test
    void deletingATaskKeepsTheOtherTasks() {
        long first = createTask("First", null, null);
        long second = createTask("Second", null, null);

        assertThat(send(HttpMethod.DELETE, "/api/v1/tasks/" + first, null).status()).isEqualTo(HttpStatus.NO_CONTENT);

        assertThat(jdbc.queryForList("SELECT id FROM tasks", Long.class)).containsExactly(second);
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private record Fixture(long u1, long u2, long a, long b, long c, long d) {
    }

    private static String tasksOf(long projectId) {
        return "/api/v1/projects/" + projectId + "/tasks";
    }

    private long createUser(String name) {
        return userRepository.save(new User(name, name.toLowerCase().replace(' ', '.') + "@example.com")).getId();
    }

    private long createProject(String name) {
        Response response = send(HttpMethod.POST, "/api/v1/projects",
                "{\"name\":\"" + name + "\",\"ownerId\":" + ownerId + "}");
        assertThat(response.status()).isEqualTo(HttpStatus.CREATED);
        return id(response);
    }

    private long createTask(String title, String description, Long assigneeId) {
        Response response = send(HttpMethod.POST, tasksOf(projectId), body(title, description, assigneeId));
        assertThat(response.status()).isEqualTo(HttpStatus.CREATED);
        return id(response);
    }

    /** Unassigned tasks of the main project; ids ascend while titles descend, so id order and title order differ. */
    private List<Long> insertTasksInReverseTitleOrder(int count) {
        Timestamp now = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
        List<Object[]> rows = new ArrayList<>();
        IntStream.range(0, count).forEach(i -> rows.add(new Object[] {
            String.format("Task %03d", count - i), "TODO", projectId, now, now}));
        jdbc.batchUpdate(
                "INSERT INTO tasks (title, status, project_id, created_at, updated_at) VALUES (?, ?, ?, ?, ?)", rows);
        return jdbc.queryForList("SELECT id FROM tasks ORDER BY id", Long.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> content(Map<String, Object> page) {
        return (List<Map<String, Object>>) page.get("content");
    }

    private static List<Long> contentIds(Map<String, Object> page) {
        return content(page).stream().map(task -> ((Number) task.get("id")).longValue()).toList();
    }

    private void assertSafeProblem(Response response, HttpStatus status, String detail) {
        assertThat(response.status()).isEqualTo(status);
        assertThat(response.contentType()).isNotNull();
        assertThat(response.contentType().equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        assertThat(response.body()).doesNotContain(SECRET_TEXT, "fk_", "SQL", "Exception", "com.taskpilot",
                "org.hibernate", "tools.jackson", "insert into");
        assertThat(response.json())
                .containsEntry("status", status.value())
                .containsEntry("title", status.getReasonPhrase())
                .containsEntry("detail", detail)
                .containsEntry("instance", response.path().split("\\?")[0]);
        if (status != HttpStatus.BAD_REQUEST) {
            // R5: field errors exist only for a rejected request; a 404 or 409 has no errors property at all.
            assertThat(response.json()).doesNotContainKey("errors");
        }
    }

    /**
     * R6: the whole response body equals the stored task, read with plain SQL: title, description (NULL stays
     * null), status, project, assignee and both timestamps.
     */
    private void assertResponseMatchesStoredTask(Response response, long id) {
        Map<String, Object> stored = jdbc.queryForMap("SELECT t.title, t.description, t.status, p.id AS project_id,"
                + " p.name AS project_name, u.id AS assignee_id, u.name AS assignee_name FROM tasks t"
                + " JOIN projects p ON p.id = t.project_id LEFT JOIN users u ON u.id = t.assignee_id WHERE t.id = ?", id);
        Map<String, Object> expected = new HashMap<>();
        expected.put("id", (int) id);
        expected.put("title", stored.get("title"));
        expected.put("description", stored.get("description"));
        expected.put("status", stored.get("status"));
        expected.put("project", Map.of("id", ((Number) stored.get("project_id")).intValue(),
                "name", stored.get("project_name")));
        expected.put("assignee", stored.get("assignee_id") == null ? null
                : Map.of("id", ((Number) stored.get("assignee_id")).intValue(), "name", stored.get("assignee_name")));
        expected.put("createdAt", storedCreatedAt(id));
        expected.put("updatedAt", storedUpdatedAt(id));

        Map<String, Object> actual = new HashMap<>(response.json());
        actual.put("createdAt", Instant.parse((String) actual.get("createdAt")));
        actual.put("updatedAt", Instant.parse((String) actual.get("updatedAt")));
        assertThat(actual).isEqualTo(expected);
    }

    private Response send(HttpMethod method, String path, String json) {
        var request = client.method(method).uri(path);
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(json);
        }
        return toResponse(path, request.exchange().expectBody(String.class).returnResult());
    }

    /** A GET whose query is already percent-encoded; a String URI template would encode the '%' again. */
    private Response getEncoded(String encodedPathAndQuery) {
        URI uri = URI.create("http://localhost:" + port + encodedPathAndQuery);
        return toResponse(encodedPathAndQuery, client.get().uri(uri).exchange().expectBody(String.class).returnResult());
    }

    private Response toResponse(String path, EntityExchangeResult<String> result) {
        return new Response(path, HttpStatus.valueOf(result.getStatus().value()), result.getResponseHeaders(),
                result.getResponseBody(), jsonMapper);
    }

    private static long id(Response response) {
        return ((Number) response.json().get("id")).longValue();
    }

    /**
     * title|description|status|project_id|assignee_id. A NULL description is written as {@code <NULL>}, so it
     * never looks like an empty string (R3); a NULL assignee is written as an empty string.
     */
    private String storedRow(long id) {
        return jdbc.queryForObject("SELECT CONCAT(title, '|', IF(description IS NULL, '<NULL>', description), '|',"
                + " status, '|', project_id, '|', COALESCE(assignee_id, '')) FROM tasks WHERE id = ?", String.class, id);
    }

    /** The stored description as SQL sees it: {@code NULL}, or the text in single quotes, so '' and NULL differ. */
    private String storedDescription(long id) {
        return jdbc.queryForObject(
                "SELECT IF(description IS NULL, 'NULL', CONCAT('''', description, '''')) FROM tasks WHERE id = ?",
                String.class, id);
    }

    /** Reads a DATETIME(6) column as UTC text, independent of the JVM and session time zones. */
    private Instant storedCreatedAt(long id) {
        return storedInstant("created_at", id);
    }

    private Instant storedUpdatedAt(long id) {
        return storedInstant("updated_at", id);
    }

    private Instant storedInstant(String column, long id) {
        return Instant.parse(jdbc.queryForObject(
                "SELECT DATE_FORMAT(" + column + ", '%Y-%m-%dT%H:%i:%s.%fZ') FROM tasks WHERE id = ?", String.class, id));
    }

    private long taskCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tasks", Long.class);
    }

    private long projectCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM projects", Long.class);
    }

    private long userCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM users", Long.class);
    }

    private static String body(String title, String description, Long assigneeId) {
        String descriptionJson = description == null ? "null" : "\"" + description + "\"";
        return "{\"title\":\"" + title + "\",\"description\":" + descriptionJson + ",\"assigneeId\":" + assigneeId + "}";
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
