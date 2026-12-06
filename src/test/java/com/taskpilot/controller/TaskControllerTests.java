package com.taskpilot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.ProjectSummary;
import com.taskpilot.dto.TaskRequest;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;
import com.taskpilot.dto.UserSummary;
import com.taskpilot.exception.InvalidRequestParameterException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.service.TaskService;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** HTTP contract of the Task API: status codes, validation and ProblemDetail responses. */
@WebMvcTest(TaskController.class)
@ExtendWith(OutputCaptureExtension.class)
class TaskControllerTests {

    /** Synthetic sensitive value: never in an error response or a log. */
    private static final String SECRET_TEXT = "canary-t8q4-secret";

    private static final String TASKS = "/api/v1/projects/3/tasks";
    private static final String TASK = "/api/v1/tasks/5";
    private static final String TASK_STATUS = "/api/v1/tasks/5/status";

    private static final Instant CREATED = Instant.parse("2026-01-02T03:04:05.123456Z");
    private static final Instant UPDATED = Instant.parse("2026-01-03T03:04:05.654321Z");

    private static final String STATUS_VALUES = "must be one of: TODO, IN_PROGRESS, DONE";

    private static final List<String> FORBIDDEN_ERROR_FRAGMENTS = List.of(
            SECRET_TEXT, "com.taskpilot", "org.hibernate", "org.springframework", "tools.jackson", "java.",
            "Exception", "SQL", "fk_", "insert into", "\tat ");

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private TaskService taskService;

    private int outputStart;

    @BeforeEach
    void markOutputStart(CapturedOutput output) {
        outputStart = output.getAll().length();
    }

    @AfterEach
    void sensitiveValuesAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart)).doesNotContain(SECRET_TEXT);
    }

    // ---- create ----------------------------------------------------------------------------------------------

    @Test
    void createReturns201WithRelativeLocationAndTheCreatedTodoTask() {
        TaskRequest request = new TaskRequest("Launch", "Countdown", 7L);
        when(taskService.create(3L, request)).thenReturn(response(5L, "Launch", "Countdown", TaskStatusDto.TODO, 7L));

        MvcTestResult result = send("POST", TASKS, body("Launch", "Countdown", "7"));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo("/api/v1/tasks/5");
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(json(result)).isEqualTo(Map.of(
                "id", 5,
                "title", "Launch",
                "description", "Countdown",
                "status", "TODO",
                "project", Map.of("id", 3, "name", "Apollo"),
                "assignee", Map.of("id", 7, "name", "User 7"),
                "createdAt", "2026-01-02T03:04:05.123456Z",
                "updatedAt", "2026-01-03T03:04:05.654321Z"));
        verify(taskService).create(3L, request);
        verifyNoMoreInteractions(taskService);
    }

    /** BR-5: the assignee is optional; omitted and null both mean unassigned, and the response says null. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"title\":\"Launch\"}", "{\"title\":\"Launch\",\"description\":null,\"assigneeId\":null}"})
    void createAcceptsAMissingOrNullAssigneeAndDescription(String json) {
        TaskRequest request = new TaskRequest("Launch", null, null);
        when(taskService.create(3L, request)).thenReturn(response(5L, "Launch", null, TaskStatusDto.TODO, null));

        MvcTestResult result = send("POST", TASKS, json);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(json(result)).isEqualTo(expectedJson(5, "Launch", null, "TODO", null));
        verify(taskService).create(3L, request);
    }

    @Test
    void createPassesValuesToTheServiceExactlyAsSubmitted() {
        TaskRequest request = new TaskRequest(" Launch ", "", 7L);
        when(taskService.create(3L, request)).thenReturn(response(5L, " Launch ", "", TaskStatusDto.TODO, 7L));

        MvcTestResult result = send("POST", TASKS, body(" Launch ", "", "7"));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        verify(taskService).create(3L, request);
    }

    @Test
    void createAcceptsValuesAtTheMaximumLength() {
        TaskRequest request = new TaskRequest("t".repeat(200), "d".repeat(5000), 7L);
        when(taskService.create(3L, request))
                .thenReturn(response(5L, request.title(), request.description(), TaskStatusDto.TODO, 7L));

        MvcTestResult result = send("POST", TASKS, body(request.title(), request.description(), "7"));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        verify(taskService).create(3L, request);
    }

    // ---- request body rules, create and update ---------------------------------------------------------------

    private static final Map<String, Object> TITLE_BLANK = Map.of("field", "title", "message", "must not be blank");
    private static final Map<String, Object> ASSIGNEE_POSITIVE =
            Map.of("field", "assigneeId", "message", "must be greater than 0");

    static Stream<Arguments> invalidTasks() {
        return Stream.of(
                Arguments.of(body("", null, "7"), List.of(TITLE_BLANK)),
                Arguments.of(body("   ", null, "7"), List.of(TITLE_BLANK)),
                Arguments.of("{\"assigneeId\":7}", List.of(TITLE_BLANK)),
                Arguments.of("{\"title\":null}", List.of(TITLE_BLANK)),
                Arguments.of(body("t".repeat(201), null, "7"),
                        List.of(Map.of("field", "title", "message", "size must be between 0 and 200"))),
                Arguments.of(body("Launch", "d".repeat(5001), "7"),
                        List.of(Map.of("field", "description", "message", "size must be between 0 and 5000"))),
                Arguments.of(body("Launch", null, "0"), List.of(ASSIGNEE_POSITIVE)),
                Arguments.of(body("Launch", null, "-1"), List.of(ASSIGNEE_POSITIVE)),
                Arguments.of("{\"description\":\"" + SECRET_TEXT + "\",\"assigneeId\":0}",
                        List.of(ASSIGNEE_POSITIVE, TITLE_BLANK)));
    }

    /** Field rules for create and for update; exactly the expected errors, service never called. */
    @ParameterizedTest
    @MethodSource("invalidTasks")
    void invalidTaskIsRejectedOnCreateAndUpdate(String json, List<Map<String, Object>> expectedErrors) {
        for (MvcTestResult result : List.of(send("POST", TASKS, json), send("PUT", TASK, json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
            assertThat(errors(problem)).containsExactlyElementsOf(expectedErrors);
        }
        verifyNoInteractions(taskService);
    }

    /** R1: an assignee id must be a JSON integer; no decimal, text or other token is converted to one. */
    @ParameterizedTest
    @ValueSource(strings = {"1.5", "7.0", "7e0", "\"7\"", "\"07\"", "\" 7\"", "\"" + SECRET_TEXT + "\"", "true",
        "{}", "[]"})
    void assigneeIdThatIsNotAJsonIntegerIsRejected(String assigneeId) {
        String json = "{\"title\":\"Launch\",\"assigneeId\":" + assigneeId + "}";

        for (MvcTestResult result : List.of(send("POST", TASKS, json), send("PUT", TASK, json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", "assigneeId", "message", "Invalid value"));
        }
        verifyNoInteractions(taskService);
    }

    @Test
    void assigneeIdBeyondTheLongRangeIsRejectedAsUnreadableBody() {
        String json = "{\"title\":\"Launch\",\"assigneeId\":99999999999999999999}";

        for (MvcTestResult result : List.of(send("POST", TASKS, json), send("PUT", TASK, json))) {
            Map<String, Object> problem =
                    assertProblem(result, HttpStatus.BAD_REQUEST, "Malformed or unreadable request body");
            assertThat(problem).doesNotContainKey("errors");
            assertThat(contentOf(result.getResponse())).doesNotContain("99999999999999999999");
        }
        verifyNoInteractions(taskService);
    }

    /** BR-3a, BR-6: no status in create or update, whatever its value, including null (T2–T7, T9). */
    @ParameterizedTest
    @ValueSource(strings = {"\"TODO\"", "\"IN_PROGRESS\"", "\"DONE\"", "null", "\"FOO\"", "1"})
    void statusFieldIsRejectedOnCreateAndUpdate(String status) {
        String json = "{\"title\":\"Launch\",\"status\":" + status + "}";

        for (MvcTestResult result : List.of(send("POST", TASKS, json), send("PUT", TASK, json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", "status", "message", "Unknown field"));
        }
        verifyNoInteractions(taskService);
    }

    /** BR-10 and the strict contract: the project and other read-only fields cannot be sent. */
    @ParameterizedTest
    @ValueSource(strings = {"STATUS", "projectId", "project", "id", "assignee", "createdAt", "updatedAt"})
    void unknownFieldIsRejectedOnCreateAndUpdate(String field) {
        String json = "{\"title\":\"Launch\",\"" + field + "\":4}";

        for (MvcTestResult result : List.of(send("POST", TASKS, json), send("PUT", TASK, json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Unknown field"));
        }
        verifyNoInteractions(taskService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"title\":\"Launch\",",
        "{\"title\":\"" + SECRET_TEXT + "\"",
        "{\"title\":\"" + SECRET_TEXT + "\" x}",
        "",
        "[]"})
    void malformedOrMissingBodyIsRejected(String json) {
        for (MvcTestResult result : List.of(
                send("POST", TASKS, json), send("PUT", TASK, json), send("PATCH", TASK_STATUS, json))) {
            Map<String, Object> problem =
                    assertProblem(result, HttpStatus.BAD_REQUEST, "Malformed or unreadable request body");
            assertThat(problem).doesNotContainKey("errors");
        }
        verifyNoInteractions(taskService);
    }

    @Test
    void nonJsonContentTypeIsRejected() {
        String json = body(SECRET_TEXT, SECRET_TEXT, "7");
        for (MvcTestResult result : List.of(
                mvc.post().uri(TASKS).contentType(MediaType.TEXT_PLAIN).content(json).exchange(),
                mvc.put().uri(TASK).contentType(MediaType.TEXT_PLAIN).content(json).exchange(),
                mvc.patch().uri(TASK_STATUS).contentType(MediaType.TEXT_PLAIN).content("{\"status\":\"DONE\"}")
                        .exchange())) {
            Map<String, Object> problem =
                    assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type");
            assertThat(problem).doesNotContainKey("errors");
        }
        verifyNoInteractions(taskService);
    }

    // ---- read, update, delete --------------------------------------------------------------------------------

    @Test
    void findByIdReturnsTheTask() {
        when(taskService.findById(5L)).thenReturn(response(5L, "Launch", null, TaskStatusDto.IN_PROGRESS, null));

        MvcTestResult result = mvc.get().uri(TASK).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).isEqualTo(expectedJson(5, "Launch", null, "IN_PROGRESS", null));
    }

    @Test
    void updateReturnsTheUpdatedTask() {
        TaskRequest request = new TaskRequest("Landing", "Eagle", 8L);
        when(taskService.update(5L, request)).thenReturn(response(5L, "Landing", "Eagle", TaskStatusDto.DONE, 8L));

        MvcTestResult result = send("PUT", TASK, body("Landing", "Eagle", "8"));

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).isEqualTo(expectedJson(5, "Landing", "Eagle", "DONE", 8));
        verify(taskService).update(5L, request);
        verifyNoMoreInteractions(taskService);
    }

    /** D3: a missing assignee and description are passed on as null, which unassigns and clears. */
    @Test
    void updateWithOnlyATitlePassesNullAssigneeAndDescription() {
        TaskRequest request = new TaskRequest("Landing", null, null);
        when(taskService.update(5L, request)).thenReturn(response(5L, "Landing", null, TaskStatusDto.TODO, null));

        MvcTestResult result = send("PUT", TASK, "{\"title\":\"Landing\"}");

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(taskService).update(5L, request);
    }

    @Test
    void deleteReturns204WithoutBody() {
        MvcTestResult result = mvc.delete().uri(TASK).exchange();

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(contentOf(result.getResponse())).isEmpty();
        verify(taskService).delete(5L);
        verifyNoMoreInteractions(taskService);
    }

    // ---- status changes --------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(TaskStatusDto.class)
    void updateStatusPassesTheStatusAndReturnsTheTask(TaskStatusDto status) {
        when(taskService.updateStatus(5L, status)).thenReturn(response(5L, "Launch", null, status, null));

        MvcTestResult result = send("PATCH", TASK_STATUS, "{\"status\":\"" + status.name() + "\"}");

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).isEqualTo(expectedJson(5, "Launch", null, status.name(), null));
        verify(taskService).updateStatus(5L, status);
        verifyNoMoreInteractions(taskService);
    }

    /** R4: only the exact constant names; numbers, numeric text, other case, spaces and unknown values are 400. */
    @ParameterizedTest
    @ValueSource(strings = {"1", "0", "\"1\"", "1.0", "\"todo\"", "\"Done\"", "\" TODO\"", "\"TODO \"", "\"\"",
        "\"FOO\"", "\"" + SECRET_TEXT + "\"", "true", "{}", "[]"})
    void invalidStatusIsRejected(String status) {
        MvcTestResult result = send("PATCH", TASK_STATUS, "{\"status\":" + status + "}");

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(errors(problem)).containsExactly(Map.of("field", "status", "message", STATUS_VALUES));
        verifyNoInteractions(taskService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":null}"})
    void missingOrNullStatusIsRejected(String json) {
        MvcTestResult result = send("PATCH", TASK_STATUS, json);

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(errors(problem)).containsExactly(Map.of("field", "status", "message", "must not be null"));
        verifyNoInteractions(taskService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"title", "assigneeId", "id"})
    void unknownFieldInAStatusChangeIsRejected(String field) {
        MvcTestResult result = send("PATCH", TASK_STATUS, "{\"status\":\"DONE\",\"" + field + "\":1}");

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
        assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Unknown field"));
        verifyNoInteractions(taskService);
    }

    // ---- path ids --------------------------------------------------------------------------------------------

    static Stream<Arguments> idRequests() {
        return Stream.of(
                Arguments.of("POST", "/api/v1/projects/%s/tasks", "projectId"),
                Arguments.of("GET", "/api/v1/projects/%s/tasks", "projectId"),
                Arguments.of("GET", "/api/v1/tasks/%s", "id"),
                Arguments.of("PUT", "/api/v1/tasks/%s", "id"),
                Arguments.of("PATCH", "/api/v1/tasks/%s/status", "id"),
                Arguments.of("DELETE", "/api/v1/tasks/%s", "id"));
    }

    @ParameterizedTest
    @MethodSource("idRequests")
    void nonNumericPathIdIsRejected(String method, String pathPattern, String field) {
        for (String id : List.of("abc", "1.5", "99999999999999999999")) {
            MvcTestResult result = send(method, String.format(pathPattern, id), validBodyFor(method));

            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Invalid value"));
        }
        verifyNoInteractions(taskService);
    }

    @ParameterizedTest
    @MethodSource("idRequests")
    void nonPositivePathIdIsRejected(String method, String pathPattern, String field) {
        for (String id : List.of("0", "-1")) {
            MvcTestResult result = send(method, String.format(pathPattern, id), validBodyFor(method));

            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
            assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "must be greater than 0"));
        }
        verifyNoInteractions(taskService);
    }

    // ---- not found and conflicts -----------------------------------------------------------------------------

    @Test
    void unknownTaskReturns404ForEveryOperation() {
        ResourceNotFoundException notFound = new ResourceNotFoundException("Task", 99L);
        when(taskService.findById(99L)).thenThrow(notFound);
        when(taskService.update(99L, new TaskRequest("Launch", null, 7L))).thenThrow(notFound);
        when(taskService.updateStatus(99L, TaskStatusDto.DONE)).thenThrow(notFound);
        doThrow(notFound).when(taskService).delete(99L);

        assertProblem(mvc.get().uri("/api/v1/tasks/99").exchange(), HttpStatus.NOT_FOUND, "Task with id 99 not found");
        assertProblem(send("PUT", "/api/v1/tasks/99", body("Launch", null, "7")),
                HttpStatus.NOT_FOUND, "Task with id 99 not found");
        assertProblem(send("PATCH", "/api/v1/tasks/99/status", "{\"status\":\"DONE\"}"),
                HttpStatus.NOT_FOUND, "Task with id 99 not found");
        assertProblem(mvc.delete().uri("/api/v1/tasks/99").exchange(),
                HttpStatus.NOT_FOUND, "Task with id 99 not found");
    }

    @Test
    void unknownProjectReturns404OnCreateAndList() {
        ResourceNotFoundException notFound = new ResourceNotFoundException("Project", 99L);
        when(taskService.create(99L, new TaskRequest("Launch", null, null))).thenThrow(notFound);
        when(taskService.findByProject(99L, null, null, null, null)).thenThrow(notFound);

        assertProblem(send("POST", "/api/v1/projects/99/tasks", "{\"title\":\"Launch\"}"),
                HttpStatus.NOT_FOUND, "Project with id 99 not found");
        assertProblem(mvc.get().uri("/api/v1/projects/99/tasks").exchange(),
                HttpStatus.NOT_FOUND, "Project with id 99 not found");
    }

    @Test
    void unknownAssigneeReturns404OnCreateAndUpdate() {
        ResourceNotFoundException notFound = new ResourceNotFoundException("User", 98L);
        when(taskService.create(3L, new TaskRequest("Launch", null, 98L))).thenThrow(notFound);
        when(taskService.update(5L, new TaskRequest("Launch", null, 98L))).thenThrow(notFound);

        assertProblem(send("POST", TASKS, body("Launch", null, "98")), HttpStatus.NOT_FOUND, "User with id 98 not found");
        assertProblem(send("PUT", TASK, body("Launch", null, "98")), HttpStatus.NOT_FOUND, "User with id 98 not found");
    }

    /** A reference deleted concurrently fails at the flush: the generic 409, with nothing internal in the body. */
    @Test
    void dataIntegrityViolationReturnsTheGeneric409() {
        when(taskService.create(3L, new TaskRequest("Launch", null, 7L))).thenThrow(new DataIntegrityViolationException(
                "insert into tasks ... fk_tasks_assignee " + SECRET_TEXT));

        MvcTestResult result = send("POST", TASKS, body("Launch", null, "7"));

        assertProblem(result, HttpStatus.CONFLICT, "The request conflicts with existing data");
    }

    // ---- list ------------------------------------------------------------------------------------------------

    @Test
    void listPassesFiltersAndRawPagingValuesAndIgnoresSorting() {
        when(taskService.findByProject(3L, TaskStatusDto.DONE, 7L, -1, 1000)).thenReturn(
                new PageResponse<>(List.of(response(5L, "Launch", null, TaskStatusDto.DONE, 7L)), 0, 100, 1, 1));

        MvcTestResult result = mvc.get()
                .uri(TASKS + "?status=DONE&assigneeId=7&page=-1&size=1000&sort=title,desc&sort=id").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).isEqualTo(Map.of(
                "content", List.of(expectedJson(5, "Launch", null, "DONE", 7)),
                "page", 0, "size", 100, "totalElements", 1, "totalPages", 1));
        verify(taskService).findByProject(3L, TaskStatusDto.DONE, 7L, -1, 1000);
        verifyNoMoreInteractions(taskService);
    }

    @Test
    void listWithoutParametersLeavesFiltersAndDefaultsToTheService() {
        when(taskService.findByProject(3L, null, null, null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        MvcTestResult result = mvc.get().uri(TASKS).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(taskService).findByProject(3L, null, null, null, null);
    }

    @ParameterizedTest
    @EnumSource(TaskStatusDto.class)
    void listAcceptsEveryStatusName(TaskStatusDto status) {
        when(taskService.findByProject(3L, status, null, null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        MvcTestResult result = mvc.get().uri(TASKS + "?status=" + status.name()).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(taskService).findByProject(3L, status, null, null, null);
    }

    /**
     * R4, query: Spring's standard conversion trims surrounding spaces. The URI is
     * passed already encoded, because {@code uri(String)} would encode {@code %} again.
     */
    @Test
    void listTrimsSpacesAroundTheStatus() {
        when(taskService.findByProject(3L, TaskStatusDto.IN_PROGRESS, null, null, null))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        MvcTestResult result = mvc.get().uri(URI.create(TASKS + "?status=%20IN_PROGRESS%20")).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(taskService).findByProject(3L, TaskStatusDto.IN_PROGRESS, null, null, null);
    }

    /** D6: empty filter values mean no filter. */
    @ParameterizedTest
    @ValueSource(strings = {"status=", "assigneeId=", "status=&assigneeId=", "status=%20"})
    void listTreatsEmptyFiltersAsAbsent(String query) {
        when(taskService.findByProject(3L, null, null, null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        MvcTestResult result = mvc.get().uri(URI.create(TASKS + "?" + query)).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(taskService).findByProject(3L, null, null, null, null);
    }

    /** R4, F11, F13: numeric, other-case and unknown status values are 400 with the allowed names. */
    @ParameterizedTest
    @ValueSource(strings = {"1", "0", "todo", "Done", "FOO", "IN-PROGRESS", SECRET_TEXT})
    void listRejectsAnInvalidStatus(String status) {
        MvcTestResult result = mvc.get().uri(TASKS + "?status=" + status).exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(errors(problem)).containsExactly(Map.of("field", "status", "message", STATUS_VALUES));
        verifyNoInteractions(taskService);
    }

    /** D7: an assignee filter must be positive. */
    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void listRejectsANonPositiveAssigneeFilter(String assigneeId) {
        MvcTestResult result = mvc.get().uri(TASKS + "?assigneeId=" + assigneeId).exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(errors(problem)).containsExactly(Map.of("field", "assigneeId", "message", "must be greater than 0"));
        verifyNoInteractions(taskService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"assigneeId=abc", "assigneeId=1.5", "assigneeId=99999999999999999999", "page=abc",
        "size=abc", "page=1.5", "size=99999999999", "assigneeId=" + SECRET_TEXT, "page=" + SECRET_TEXT,
        "size=" + SECRET_TEXT})
    void listRejectsANonNumericValue(String query) {
        MvcTestResult result = mvc.get().uri(TASKS + "?" + query).exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        String field = query.substring(0, query.indexOf('='));
        assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Invalid value"));
        verifyNoInteractions(taskService);
    }

    @Test
    void listWithAnUnsupportedPageReturns400WithTheParameterName() {
        when(taskService.findByProject(3L, null, null, Integer.MAX_VALUE, 100))
                .thenThrow(new InvalidRequestParameterException("page"));

        MvcTestResult result = mvc.get().uri(TASKS + "?page=2147483647&size=100").exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(errors(problem)).containsExactly(Map.of("field", "page", "message", "Invalid value"));
        assertThat(contentOf(result.getResponse())).doesNotContain("2147483647", "214748364700");
    }

    // ---- routes ----------------------------------------------------------------------------------------------

    /** There is no global task listing. */
    @Test
    void globalTaskCollectionDoesNotExist() {
        for (MvcTestResult result : List.of(
                mvc.get().uri("/api/v1/tasks").exchange(), send("POST", "/api/v1/tasks", body("Launch", null, "7")))) {
            assertProblem(result, HttpStatus.NOT_FOUND, "Resource not found");
        }
        verifyNoInteractions(taskService);
    }

    static Stream<Arguments> unsupportedMethods() {
        return Stream.of(
                Arguments.of("PATCH", TASK, List.of("GET", "PUT", "DELETE")),
                Arguments.of("POST", TASK, List.of("GET", "PUT", "DELETE")),
                Arguments.of("PUT", TASK_STATUS, List.of("PATCH")),
                Arguments.of("DELETE", TASKS, List.of("GET", "POST")));
    }

    @ParameterizedTest
    @MethodSource("unsupportedMethods")
    void unsupportedMethodReturns405WithAllowHeader(String method, String path, List<String> allowed) {
        MvcTestResult result = send(method, path, "{\"status\":\"DONE\"}");

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "Method '" + method + "' is not supported.");
        String allow = result.getResponse().getHeader(HttpHeaders.ALLOW);
        assertThat(allow).isNotNull();
        assertThat(Stream.of(allow.split(",")).map(String::trim)).containsExactlyInAnyOrderElementsOf(allowed);
        verifyNoInteractions(taskService);
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private static String validBodyFor(String method) {
        return switch (method) {
            case "PATCH" -> "{\"status\":\"DONE\"}";
            case "POST", "PUT" -> body("Launch", null, "7");
            default -> null;
        };
    }

    private MvcTestResult send(String method, String path, String json) {
        var request = switch (method) {
            case "POST" -> mvc.post().uri(path);
            case "PUT" -> mvc.put().uri(path);
            case "PATCH" -> mvc.patch().uri(path);
            case "GET" -> mvc.get().uri(path);
            case "DELETE" -> mvc.delete().uri(path);
            default -> throw new IllegalArgumentException(method);
        };
        return json == null ? request.exchange() : request.contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    /**
     * Checks status, title, detail, instance (the request path), content type and that
     * the body contains nothing internal or sensitive.
     */
    private Map<String, Object> assertProblem(MvcTestResult result, HttpStatus status, String detail) {
        MockHttpServletResponse response = result.getResponse();
        assertThat(result.getUnresolvedException()).isNull();
        assertThat(response.getStatus()).isEqualTo(status.value());
        assertThat(MediaType.parseMediaType(response.getContentType())
                .equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        String content = contentOf(response);
        assertThat(FORBIDDEN_ERROR_FRAGMENTS)
                .allSatisfy(fragment -> assertThat(content).doesNotContainIgnoringCase(fragment));
        Map<String, Object> problem = jsonMapper.readValue(content, JSON_OBJECT);
        assertThat(problem)
                .containsEntry("status", status.value())
                .containsEntry("title", status.getReasonPhrase())
                .containsEntry("detail", detail)
                .containsEntry("instance", result.getRequest().getRequestURI());
        if (status != HttpStatus.BAD_REQUEST) {
            // R5: field errors exist only for a rejected request; a 404 or 409 has no errors property at all.
            assertThat(problem).doesNotContainKey("errors");
        }
        return problem;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> errors(Map<String, Object> problem) {
        return (List<Map<String, Object>>) problem.get("errors");
    }

    private Map<String, Object> json(MvcTestResult result) {
        return jsonMapper.readValue(contentOf(result.getResponse()), JSON_OBJECT);
    }

    private static String contentOf(MockHttpServletResponse response) {
        try {
            return response.getContentAsString(StandardCharsets.UTF_8);
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A request body; a null description is written as JSON null, the assignee id as given. */
    private static String body(String title, String description, String assigneeId) {
        String descriptionJson = description == null ? "null" : "\"" + description + "\"";
        return "{\"title\":\"" + title + "\",\"description\":" + descriptionJson + ",\"assigneeId\":" + assigneeId + "}";
    }

    /** The complete JSON body that {@link #response} serializes to; null values stay JSON null. */
    private static Map<String, Object> expectedJson(
            int id, String title, String description, String status, Integer assigneeId) {
        Map<String, Object> json = new HashMap<>(Map.of(
                "id", id,
                "title", title,
                "status", status,
                "project", Map.of("id", 3, "name", "Apollo"),
                "createdAt", "2026-01-02T03:04:05.123456Z",
                "updatedAt", "2026-01-03T03:04:05.654321Z"));
        json.put("description", description);
        json.put("assignee", assigneeId == null ? null : Map.of("id", assigneeId, "name", "User " + assigneeId));
        return json;
    }

    private static TaskResponse response(long id, String title, String description, TaskStatusDto status,
            Long assigneeId) {
        UserSummary assignee = assigneeId == null ? null : new UserSummary(assigneeId, "User " + assigneeId);
        return new TaskResponse(id, title, description, status, new ProjectSummary(3L, "Apollo"), assignee,
                CREATED, UPDATED);
    }
}
