package com.taskpilot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.ProjectRequest;
import com.taskpilot.dto.ProjectResponse;
import com.taskpilot.dto.UserSummary;
import com.taskpilot.exception.ConflictException;
import com.taskpilot.exception.InvalidRequestParameterException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.service.ProjectService;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** HTTP contract of the Project API: status codes, validation and ProblemDetail responses. */
@WebMvcTest(ProjectController.class)
@ExtendWith(OutputCaptureExtension.class)
class ProjectControllerTests {

    /** Synthetic sensitive value: never in an error response or a log. */
    private static final String SECRET_TEXT = "canary-p7x3-secret";

    private static final Instant CREATED = Instant.parse("2026-01-02T03:04:05.123456Z");
    private static final Instant UPDATED = Instant.parse("2026-01-03T03:04:05.654321Z");

    private static final List<String> FORBIDDEN_ERROR_FRAGMENTS = List.of(
            SECRET_TEXT, "com.taskpilot", "org.hibernate", "org.springframework", "java.", "Exception", "SQL",
            "fk_", "insert into", "\tat ");

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private ProjectService projectService;

    private int outputStart;

    @BeforeEach
    void markOutputStart(CapturedOutput output) {
        outputStart = output.getAll().length();
    }

    @AfterEach
    void sensitiveValuesAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart)).doesNotContain(SECRET_TEXT);
    }

    @Test
    void createReturns201WithLocationAndTheCreatedProject() {
        ProjectRequest request = new ProjectRequest("Apollo", "Moon", 7L);
        when(projectService.create(request)).thenReturn(response(3L, "Apollo", "Moon", 7L));

        MvcTestResult result = send("POST", "/api/v1/projects", body("Apollo", "Moon", 7));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo("/api/v1/projects/3");
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(json(result)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "id", 3,
                "name", "Apollo",
                "description", "Moon",
                "owner", Map.of("id", 7, "name", "Owner 7"),
                "createdAt", "2026-01-02T03:04:05.123456Z",
                "updatedAt", "2026-01-03T03:04:05.654321Z"));
        verify(projectService).create(request);
    }

    /** D4: description is optional; null, missing and empty are passed on as submitted. */
    @ParameterizedTest
    @ValueSource(strings = {
        "{\"name\":\"Apollo\",\"ownerId\":7}",
        "{\"name\":\"Apollo\",\"description\":null,\"ownerId\":7}"})
    void createAcceptsAMissingOrNullDescription(String json) {
        ProjectRequest request = new ProjectRequest("Apollo", null, 7L);
        when(projectService.create(request)).thenReturn(response(3L, "Apollo", null, 7L));

        MvcTestResult result = send("POST", "/api/v1/projects", json);

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(json(result)).isEqualTo(expectedJson(3, "Apollo", null, 7));
        verify(projectService).create(request);
    }

    @Test
    void createPassesValuesToTheServiceExactlyAsSubmitted() {
        ProjectRequest request = new ProjectRequest(" Apollo ", "", 7L);
        when(projectService.create(request)).thenReturn(response(3L, " Apollo ", "", 7L));

        MvcTestResult result = send("POST", "/api/v1/projects", body(" Apollo ", "", 7));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        verify(projectService).create(request);
    }

    @Test
    void createAcceptsValuesAtTheMaximumLength() {
        ProjectRequest request = new ProjectRequest("n".repeat(150), "d".repeat(2000), 7L);
        when(projectService.create(request)).thenReturn(response(3L, request.name(), request.description(), 7L));

        MvcTestResult result = send("POST", "/api/v1/projects", body(request.name(), request.description(), 7));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        verify(projectService).create(request);
    }

    private static final Map<String, Object> NAME_BLANK = Map.of("field", "name", "message", "must not be blank");
    private static final Map<String, Object> OWNER_NULL = Map.of("field", "ownerId", "message", "must not be null");
    private static final Map<String, Object> OWNER_POSITIVE =
            Map.of("field", "ownerId", "message", "must be greater than 0");

    static Stream<Arguments> invalidProjects() {
        return Stream.of(
                Arguments.of(body("", null, 7), List.of(NAME_BLANK)),
                Arguments.of(body("   ", null, 7), List.of(NAME_BLANK)),
                Arguments.of("{\"ownerId\":7}", List.of(NAME_BLANK)),
                Arguments.of("{\"name\":null,\"ownerId\":7}", List.of(NAME_BLANK)),
                Arguments.of(body("n".repeat(151), null, 7),
                        List.of(Map.of("field", "name", "message", "size must be between 0 and 150"))),
                Arguments.of(body("Apollo", "d".repeat(2001), 7),
                        List.of(Map.of("field", "description", "message", "size must be between 0 and 2000"))),
                Arguments.of("{\"name\":\"Apollo\"}", List.of(OWNER_NULL)),
                Arguments.of("{\"name\":\"Apollo\",\"ownerId\":null}", List.of(OWNER_NULL)),
                Arguments.of(body("Apollo", null, 0), List.of(OWNER_POSITIVE)),
                Arguments.of(body("Apollo", null, -1), List.of(OWNER_POSITIVE)),
                Arguments.of("{\"description\":\"" + SECRET_TEXT + "\"}", List.of(NAME_BLANK, OWNER_NULL)));
    }

    /** Field rules, for create and for update; exactly the expected errors, service never called. */
    @ParameterizedTest
    @MethodSource("invalidProjects")
    void invalidProjectIsRejectedOnCreateAndUpdate(String json, List<Map<String, Object>> expectedErrors) {
        for (MvcTestResult result : List.of(
                send("POST", "/api/v1/projects", json), send("PUT", "/api/v1/projects/3", json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
            assertThat(errors(problem)).containsExactlyElementsOf(expectedErrors);
        }
        verifyNoInteractions(projectService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"abc\"", "\"" + SECRET_TEXT + "\"", "{}", "[]"})
    void ownerIdOfTheWrongTypeIsRejected(String ownerId) {
        String json = "{\"name\":\"Apollo\",\"ownerId\":" + ownerId + "}";

        for (MvcTestResult result : List.of(
                send("POST", "/api/v1/projects", json), send("PUT", "/api/v1/projects/3", json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", "ownerId", "message", "Invalid value"));
        }
        verifyNoInteractions(projectService);
    }

    /** R1: an id in a body must be a JSON integer; no decimal or text is converted to one. */
    @ParameterizedTest
    @ValueSource(strings = {"1.5", "7.0", "7e0", "\"7\"", "\"07\"", "\" 7\"", "true"})
    void ownerIdThatIsNotAJsonIntegerIsRejected(String ownerId) {
        String json = "{\"name\":\"Apollo\",\"ownerId\":" + ownerId + "}";

        for (MvcTestResult result : List.of(
                send("POST", "/api/v1/projects", json), send("PUT", "/api/v1/projects/3", json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", "ownerId", "message", "Invalid value"));
        }
        verifyNoInteractions(projectService);
    }

    /** A number too large for a long is a JSON parsing error in the existing handler, without a field entry. */
    @Test
    void ownerIdBeyondTheLongRangeIsRejectedAsUnreadableBody() {
        String json = "{\"name\":\"Apollo\",\"ownerId\":99999999999999999999}";

        for (MvcTestResult result : List.of(
                send("POST", "/api/v1/projects", json), send("PUT", "/api/v1/projects/3", json))) {
            Map<String, Object> problem =
                    assertProblem(result, HttpStatus.BAD_REQUEST, "Malformed or unreadable request body");
            assertThat(problem).doesNotContainKey("errors");
            assertThat(contentOf(result.getResponse())).doesNotContain("99999999999999999999");
        }
        verifyNoInteractions(projectService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "owner", "createdAt", "updatedAt", "tasks"})
    void unknownFieldIsRejected(String field) {
        String json = "{\"name\":\"Apollo\",\"ownerId\":7,\"" + field + "\":\"1\"}";

        for (MvcTestResult result : List.of(
                send("POST", "/api/v1/projects", json), send("PUT", "/api/v1/projects/3", json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Unknown field"));
        }
        verifyNoInteractions(projectService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"name\":\"Apollo\",",
        "{\"name\":\"" + SECRET_TEXT + "\",\"ownerId\":7",
        "{\"name\":\"" + SECRET_TEXT + "\" x}",
        "",
        "[]"})
    void malformedOrMissingBodyIsRejectedOnCreateAndUpdate(String json) {
        for (MvcTestResult result : List.of(
                send("POST", "/api/v1/projects", json), send("PUT", "/api/v1/projects/3", json))) {
            Map<String, Object> problem =
                    assertProblem(result, HttpStatus.BAD_REQUEST, "Malformed or unreadable request body");
            assertThat(problem).doesNotContainKey("errors");
        }
        verifyNoInteractions(projectService);
    }

    @Test
    void nonJsonContentTypeIsRejected() {
        MvcTestResult result = mvc.post().uri("/api/v1/projects")
                .contentType(MediaType.TEXT_PLAIN).content(body("Apollo", null, 7)).exchange();

        assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type");
        verifyNoInteractions(projectService);
    }

    @Test
    void nonJsonContentTypeIsRejectedOnUpdate() {
        MvcTestResult result = mvc.put().uri("/api/v1/projects/3")
                .contentType(MediaType.TEXT_PLAIN).content(body(SECRET_TEXT, SECRET_TEXT, 7)).exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type");
        assertThat(problem).doesNotContainKey("errors");
        verifyNoInteractions(projectService);
    }

    @Test
    void findByIdReturnsTheProject() {
        when(projectService.findById(3L)).thenReturn(response(3L, "Apollo", null, 7L));

        MvcTestResult result = mvc.get().uri("/api/v1/projects/3").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).isEqualTo(expectedJson(3, "Apollo", null, 7));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "1.5", "99999999999999999999"})
    void nonNumericIdIsRejected(String id) {
        for (String method : List.of("GET", "PUT", "DELETE")) {
            MvcTestResult result = send(method, "/api/v1/projects/" + id, body("Apollo", null, 7));

            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", "id", "message", "Invalid value"));
        }
        verifyNoInteractions(projectService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void nonPositiveIdIsRejected(String id) {
        for (String method : List.of("GET", "PUT", "DELETE")) {
            MvcTestResult result = send(method, "/api/v1/projects/" + id, body("Apollo", null, 7));

            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
            assertThat(errors(problem)).containsExactly(Map.of("field", "id", "message", "must be greater than 0"));
        }
        verifyNoInteractions(projectService);
    }

    @Test
    void unknownProjectReturns404() {
        ResourceNotFoundException notFound = new ResourceNotFoundException("Project", 99L);
        when(projectService.findById(99L)).thenThrow(notFound);
        when(projectService.update(99L, new ProjectRequest("Apollo", null, 7L))).thenThrow(notFound);
        doThrow(notFound).when(projectService).delete(99L);

        for (String method : List.of("GET", "PUT", "DELETE")) {
            MvcTestResult result = send(method, "/api/v1/projects/99", body("Apollo", null, 7));

            assertProblem(result, HttpStatus.NOT_FOUND, "Project with id 99 not found");
        }
    }

    /** D3: an unknown owner is the existing User 404, on create and on update. */
    @Test
    void unknownOwnerReturns404() {
        ResourceNotFoundException notFound = new ResourceNotFoundException("User", 98L);
        when(projectService.create(new ProjectRequest("Apollo", null, 98L))).thenThrow(notFound);
        when(projectService.update(3L, new ProjectRequest("Apollo", null, 98L))).thenThrow(notFound);

        assertProblem(send("POST", "/api/v1/projects", body("Apollo", null, 98)),
                HttpStatus.NOT_FOUND, "User with id 98 not found");
        assertProblem(send("PUT", "/api/v1/projects/3", body("Apollo", null, 98)),
                HttpStatus.NOT_FOUND, "User with id 98 not found");
    }

    @Test
    void findAllPassesRawPagingValuesAndIgnoresSorting() {
        when(projectService.findAll(-1, 1000)).thenReturn(
                new PageResponse<>(List.of(response(3L, "Apollo", null, 7L)), 0, 100, 1, 1));

        MvcTestResult result = mvc.get().uri("/api/v1/projects?page=-1&size=1000&sort=name,desc&sort=id").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        Map<String, Object> page = json(result);
        assertThat(page).containsEntry("page", 0).containsEntry("size", 100)
                .containsEntry("totalElements", 1).containsEntry("totalPages", 1);
        assertThat(page.get("content")).isEqualTo(List.of(expectedJson(3, "Apollo", null, 7)));
        verify(projectService).findAll(-1, 1000);
    }

    @Test
    void findAllWithoutPagingValuesLeavesTheDefaultsToTheService() {
        when(projectService.findAll(null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        MvcTestResult result = mvc.get().uri("/api/v1/projects").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(projectService).findAll(null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=abc", "size=abc", "page=1.5", "size=99999999999"})
    void nonNumericPagingValueIsRejected(String query) {
        MvcTestResult result = mvc.get().uri("/api/v1/projects?" + query).exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        String field = query.substring(0, query.indexOf('='));
        assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Invalid value"));
        verifyNoInteractions(projectService);
    }

    @Test
    void unsupportedPageReturns400WithTheParameterName() {
        when(projectService.findAll(Integer.MAX_VALUE, 100)).thenThrow(new InvalidRequestParameterException("page"));

        MvcTestResult result = mvc.get().uri("/api/v1/projects?page=2147483647&size=100").exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(errors(problem)).containsExactly(Map.of("field", "page", "message", "Invalid value"));
        assertThat(contentOf(result.getResponse())).doesNotContain("2147483647");
    }

    @Test
    void updateReturnsTheUpdatedProject() {
        ProjectRequest request = new ProjectRequest("Apollo 11", "Landing", 8L);
        when(projectService.update(3L, request)).thenReturn(response(3L, "Apollo 11", "Landing", 8L));

        MvcTestResult result = send("PUT", "/api/v1/projects/3", body("Apollo 11", "Landing", 8));

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).isEqualTo(expectedJson(3, "Apollo 11", "Landing", 8));
        verify(projectService).update(3L, request);
    }

    @Test
    void deleteReturns204WithoutBody() {
        MvcTestResult result = mvc.delete().uri("/api/v1/projects/3").exchange();

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(contentOf(result.getResponse())).isEmpty();
        verify(projectService).delete(3L);
    }

    @Test
    void deleteOfProjectWithTasksReturns409() {
        doThrow(new ConflictException("Project cannot be deleted because it contains tasks"))
                .when(projectService).delete(3L);

        MvcTestResult result = mvc.delete().uri("/api/v1/projects/3").exchange();

        assertProblem(result, HttpStatus.CONFLICT, "Project cannot be deleted because it contains tasks");
    }

    @Test
    void unsupportedMethodOnAProjectReturns405WithAllowHeader() {
        MvcTestResult result = mvc.patch().uri("/api/v1/projects/3")
                .contentType(MediaType.APPLICATION_JSON).content(body(SECRET_TEXT, null, 7)).exchange();

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "Method 'PATCH' is not supported.");
        assertThat(allowedMethods(result)).containsExactlyInAnyOrder("GET", "PUT", "DELETE");
        verifyNoInteractions(projectService);
    }

    @Test
    void unsupportedMethodOnTheCollectionReturns405WithAllowHeader() {
        MvcTestResult result = mvc.delete().uri("/api/v1/projects").exchange();

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "Method 'DELETE' is not supported.");
        assertThat(allowedMethods(result)).containsExactlyInAnyOrder("GET", "POST");
        verifyNoInteractions(projectService);
    }

    private static List<String> allowedMethods(MvcTestResult result) {
        String allow = result.getResponse().getHeader(HttpHeaders.ALLOW);
        assertThat(allow).isNotNull();
        return Stream.of(allow.split(",")).map(String::trim).toList();
    }

    private MvcTestResult send(String method, String path, String json) {
        var request = switch (method) {
            case "POST" -> mvc.post().uri(path);
            case "PUT" -> mvc.put().uri(path);
            case "GET" -> mvc.get().uri(path);
            case "DELETE" -> mvc.delete().uri(path);
            default -> throw new IllegalArgumentException(method);
        };
        return request.contentType(MediaType.APPLICATION_JSON).content(json).exchange();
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

    /** A request body; a null description is written as JSON null. */
    private static String body(String name, String description, long ownerId) {
        String descriptionJson = description == null ? "null" : "\"" + description + "\"";
        return "{\"name\":\"" + name + "\",\"description\":" + descriptionJson + ",\"ownerId\":" + ownerId + "}";
    }

    /** The complete JSON body that {@link #response} serializes to; a null description stays a JSON null. */
    private static Map<String, Object> expectedJson(int id, String name, String description, int ownerId) {
        Map<String, Object> json = new java.util.HashMap<>(Map.of(
                "id", id,
                "name", name,
                "owner", Map.of("id", ownerId, "name", "Owner " + ownerId),
                "createdAt", "2026-01-02T03:04:05.123456Z",
                "updatedAt", "2026-01-03T03:04:05.654321Z"));
        json.put("description", description);
        return json;
    }

    private static ProjectResponse response(long id, String name, String description, long ownerId) {
        return new ProjectResponse(id, name, description, new UserSummary(ownerId, "Owner " + ownerId), CREATED, UPDATED);
    }
}
