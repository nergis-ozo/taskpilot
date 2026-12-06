package com.taskpilot.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.UserRequest;
import com.taskpilot.dto.UserResponse;
import com.taskpilot.exception.ConflictException;
import com.taskpilot.exception.InvalidRequestParameterException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.service.UserService;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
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

/** HTTP contract of the User API: status codes, validation and ProblemDetail responses. */
@WebMvcTest(UserController.class)
@ExtendWith(OutputCaptureExtension.class)
class UserControllerTests {

    /** Synthetic sensitive value. It may be echoed in a successful response, never in an error or a log. */
    private static final String SECRET_EMAIL = "canary-7q4z-secret@example.com";

    private static final Instant CREATED = Instant.parse("2026-01-02T03:04:05.123456Z");
    private static final Instant UPDATED = Instant.parse("2026-01-03T03:04:05.654321Z");

    private static final List<String> FORBIDDEN_ERROR_FRAGMENTS = List.of(
            SECRET_EMAIL, "com.taskpilot", "org.hibernate", "org.springframework", "java.", "Exception", "SQL",
            "Duplicate entry", "uk_users_email", "insert into", "\tat ");

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private UserService userService;

    private int outputStart;

    @BeforeEach
    void markOutputStart(CapturedOutput output) {
        outputStart = output.getAll().length();
    }

    @AfterEach
    void sensitiveValuesAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart)).doesNotContainIgnoringCase(SECRET_EMAIL);
    }

    @Test
    void createReturns201WithLocationAndTheCreatedUser() {
        UserRequest request = new UserRequest("Ana", "ana@example.com");
        when(userService.create(request)).thenReturn(response(7L, "Ana", "ana@example.com"));

        MvcTestResult result = send("POST", "/api/v1/users", body("Ana", "ana@example.com"));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isEqualTo("/api/v1/users/7");
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_JSON_VALUE);
        assertThat(json(result)).containsExactlyInAnyOrderEntriesOf(Map.of(
                "id", 7,
                "name", "Ana",
                "email", "ana@example.com",
                "createdAt", "2026-01-02T03:04:05.123456Z",
                "updatedAt", "2026-01-03T03:04:05.654321Z"));
        verify(userService).create(request);
    }

    @Test
    void createPassesValuesToTheServiceExactlyAsSubmitted() {
        UserRequest request = new UserRequest(" Ana ", "Ana@Example.COM");
        when(userService.create(request)).thenReturn(response(7L, " Ana ", "Ana@Example.COM"));

        MvcTestResult result = send("POST", "/api/v1/users", body(" Ana ", "Ana@Example.COM"));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        verify(userService).create(request);
    }

    @Test
    void createAcceptsValuesAtTheMaximumLength() {
        UserRequest request = new UserRequest("n".repeat(100), emailOfLength(255));
        when(userService.create(request)).thenReturn(response(7L, request.name(), request.email()));

        MvcTestResult result = send("POST", "/api/v1/users", body(request.name(), request.email()));

        assertThat(result).hasStatus(HttpStatus.CREATED);
        verify(userService).create(request);
    }

    private static final Map<String, Object> NAME_BLANK = Map.of("field", "name", "message", "must not be blank");
    private static final Map<String, Object> EMAIL_BLANK = Map.of("field", "email", "message", "must not be blank");
    private static final Map<String, Object> EMAIL_FORMAT =
            Map.of("field", "email", "message", "must be a well-formed email address");

    static Stream<Arguments> invalidUsers() {
        return Stream.of(
                Arguments.of("{\"name\":\"\",\"email\":\"ana@example.com\"}", List.of(NAME_BLANK)),
                Arguments.of("{\"name\":\"   \",\"email\":\"ana@example.com\"}", List.of(NAME_BLANK)),
                Arguments.of("{\"email\":\"ana@example.com\"}", List.of(NAME_BLANK)),
                Arguments.of("{\"name\":null,\"email\":\"ana@example.com\"}", List.of(NAME_BLANK)),
                Arguments.of(body("n".repeat(101), "ana@example.com"),
                        List.of(Map.of("field", "name", "message", "size must be between 0 and 100"))),
                Arguments.of(body("Ana", ""), List.of(EMAIL_BLANK)),
                Arguments.of(body("Ana", "   "), List.of(EMAIL_FORMAT, EMAIL_BLANK)),
                Arguments.of("{\"name\":\"Ana\"}", List.of(EMAIL_BLANK)),
                Arguments.of(body("Ana", "not-an-email"), List.of(EMAIL_FORMAT)),
                Arguments.of(body("Ana", SECRET_EMAIL.replace("@", "")), List.of(EMAIL_FORMAT)),
                Arguments.of(body("Ana", emailOfLength(256)),
                        List.of(Map.of("field", "email", "message", "size must be between 0 and 255"))));
    }

    /** E12 and the name rules, for create and for update; exactly the expected errors, service never called. */
    @ParameterizedTest
    @MethodSource("invalidUsers")
    void invalidUserIsRejectedOnCreateAndUpdate(String json, List<Map<String, Object>> expectedErrors) {
        for (MvcTestResult result : List.of(send("POST", "/api/v1/users", json), send("PUT", "/api/v1/users/7", json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
            assertThat(errors(problem)).containsExactlyElementsOf(expectedErrors);
        }
        verifyNoInteractions(userService);
    }

    @Test
    void severalErrorsAreReportedSortedByFieldAndMessage() {
        MvcTestResult result = send("POST", "/api/v1/users", body("", "not-an-email"));

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
        assertThat(errors(problem)).containsExactly(
                Map.of("field", "email", "message", "must be a well-formed email address"),
                Map.of("field", "name", "message", "must not be blank"));
        verifyNoInteractions(userService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "createdAt", "updatedAt", "role"})
    void unknownFieldIsRejected(String field) {
        String json = "{\"name\":\"Ana\",\"email\":\"ana@example.com\",\"" + field + "\":\"1\"}";

        for (MvcTestResult result : List.of(send("POST", "/api/v1/users", json), send("PUT", "/api/v1/users/7", json))) {
            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request body is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Unknown field"));
        }
        verifyNoInteractions(userService);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"name\":\"Ana\",",
        "{\"name\":\"Ana\",\"email\":\"" + SECRET_EMAIL + "\"",
        "{\"name\":\"Ana\",\"email\":\"" + SECRET_EMAIL + "\" x}",
        "",
        "[]"})
    void malformedOrMissingBodyIsRejectedOnCreateAndUpdate(String json) {
        for (MvcTestResult result : List.of(send("POST", "/api/v1/users", json), send("PUT", "/api/v1/users/7", json))) {
            Map<String, Object> problem =
                    assertProblem(result, HttpStatus.BAD_REQUEST, "Malformed or unreadable request body");
            assertThat(problem).doesNotContainKey("errors");
        }
        verifyNoInteractions(userService);
    }

    /** F1: a well-formed page whose offset the database cannot serve. */
    @Test
    void unsupportedPageReturns400WithTheParameterName() {
        when(userService.findAll(Integer.MAX_VALUE, 100)).thenThrow(new InvalidRequestParameterException("page"));

        MvcTestResult result = mvc.get().uri("/api/v1/users?page=2147483647&size=100").exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        assertThat(errors(problem)).containsExactly(Map.of("field", "page", "message", "Invalid value"));
        assertThat(contentOf(result.getResponse())).doesNotContain("2147483647");
    }

    @Test
    void nonJsonContentTypeIsRejected() {
        MvcTestResult result = mvc.post().uri("/api/v1/users")
                .contentType(MediaType.TEXT_PLAIN).content(body("Ana", "ana@example.com")).exchange();

        assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type");
        verifyNoInteractions(userService);
    }

    @Test
    void findByIdReturnsTheUser() {
        when(userService.findById(7L)).thenReturn(response(7L, "Ana", "ana@example.com"));

        MvcTestResult result = mvc.get().uri("/api/v1/users/7").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).containsEntry("id", 7).containsEntry("email", "ana@example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "1.5", "99999999999999999999"})
    void nonNumericIdIsRejected(String id) {
        for (String method : List.of("GET", "PUT", "DELETE")) {
            MvcTestResult result = send(method, "/api/v1/users/" + id, body("Ana", "ana@example.com"));

            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
            assertThat(errors(problem)).containsExactly(Map.of("field", "id", "message", "Invalid value"));
        }
        verifyNoInteractions(userService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void nonPositiveIdIsRejected(String id) {
        for (String method : List.of("GET", "PUT", "DELETE")) {
            MvcTestResult result = send(method, "/api/v1/users/" + id, body("Ana", "ana@example.com"));

            Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request validation failed");
            assertThat(errors(problem)).containsExactly(Map.of("field", "id", "message", "must be greater than 0"));
        }
        verifyNoInteractions(userService);
    }

    @Test
    void unknownUserReturns404() {
        ResourceNotFoundException notFound = new ResourceNotFoundException("User", 99L);
        when(userService.findById(99L)).thenThrow(notFound);
        when(userService.update(99L, new UserRequest("Ana", "ana@example.com"))).thenThrow(notFound);
        doThrow(notFound).when(userService).delete(99L);

        for (String method : List.of("GET", "PUT", "DELETE")) {
            MvcTestResult result = send(method, "/api/v1/users/99", body("Ana", "ana@example.com"));

            assertProblem(result, HttpStatus.NOT_FOUND, "User with id 99 not found");
        }
    }

    @Test
    void findAllPassesRawPagingValuesAndIgnoresSorting() {
        when(userService.findAll(-1, 1000)).thenReturn(
                new PageResponse<>(List.of(response(7L, "Ana", "ana@example.com")), 0, 100, 1, 1));

        MvcTestResult result = mvc.get().uri("/api/v1/users?page=-1&size=1000&sort=name,desc&sort=email").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        Map<String, Object> page = json(result);
        assertThat(page).containsEntry("page", 0).containsEntry("size", 100)
                .containsEntry("totalElements", 1).containsEntry("totalPages", 1);
        assertThat(page.get("content")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST).hasSize(1);
        verify(userService).findAll(-1, 1000);
    }

    @Test
    void findAllWithoutPagingValuesLeavesTheDefaultsToTheService() {
        when(userService.findAll(null, null)).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        MvcTestResult result = mvc.get().uri("/api/v1/users").exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        verify(userService).findAll(null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=abc", "size=abc", "page=1.5", "size=99999999999"})
    void nonNumericPagingValueIsRejected(String query) {
        MvcTestResult result = mvc.get().uri("/api/v1/users?" + query).exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.BAD_REQUEST, "Request parameter is invalid");
        String field = query.substring(0, query.indexOf('='));
        assertThat(errors(problem)).containsExactly(Map.of("field", field, "message", "Invalid value"));
        verifyNoInteractions(userService);
    }

    @Test
    void updateReturnsTheUpdatedUser() {
        UserRequest request = new UserRequest("Ana Maria", "ana@example.com");
        when(userService.update(7L, request)).thenReturn(response(7L, "Ana Maria", "ana@example.com"));

        MvcTestResult result = send("PUT", "/api/v1/users/7", body("Ana Maria", "ana@example.com"));

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(json(result)).containsEntry("name", "Ana Maria");
        verify(userService).update(7L, request);
    }

    @Test
    void emailConflictFromTheServiceReturns409() {
        when(userService.create(any())).thenThrow(new ConflictException("Email already in use"));
        when(userService.update(anyLong(), any())).thenThrow(new ConflictException("Email already in use"));

        assertProblem(send("POST", "/api/v1/users", body("Ana", SECRET_EMAIL)),
                HttpStatus.CONFLICT, "Email already in use");
        assertProblem(send("PUT", "/api/v1/users/7", body("Ana", SECRET_EMAIL)),
                HttpStatus.CONFLICT, "Email already in use");
    }

    /** E9: the database constraint path gives the same answer, without database details. */
    @Test
    void emailConstraintViolationOfARaceReturns409WithoutDatabaseDetails() {
        SQLException duplicate = new SQLException(
                "Duplicate entry '" + SECRET_EMAIL + "' for key 'users.uk_users_email'", "23000", 1062);
        when(userService.create(any())).thenThrow(new DataIntegrityViolationException(
                "could not execute statement [insert into users (email) values ('" + SECRET_EMAIL + "')]",
                new ConstraintViolationException(
                        "could not execute statement", duplicate, ConstraintKind.UNIQUE, "users.uk_users_email")));

        MvcTestResult result = send("POST", "/api/v1/users", body("Ana", SECRET_EMAIL));

        assertProblem(result, HttpStatus.CONFLICT, "Email already in use");
    }

    @Test
    void deleteReturns204WithoutBody() {
        MvcTestResult result = mvc.delete().uri("/api/v1/users/7").exchange();

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(contentOf(result.getResponse())).isEmpty();
        verify(userService).delete(7L);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "User cannot be deleted because it owns projects",
        "User cannot be deleted because it is assigned to tasks"})
    void restrictedDeleteReturns409(String message) {
        doThrow(new ConflictException(message)).when(userService).delete(7L);

        MvcTestResult result = mvc.delete().uri("/api/v1/users/7").exchange();

        assertProblem(result, HttpStatus.CONFLICT, message);
    }

    @Test
    void unsupportedMethodOnAUserReturns405WithAllowHeader() {
        MvcTestResult result = mvc.patch().uri("/api/v1/users/7")
                .contentType(MediaType.APPLICATION_JSON).content(body("Ana", SECRET_EMAIL)).exchange();

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "Method 'PATCH' is not supported.");
        assertThat(allowedMethods(result)).containsExactlyInAnyOrder("GET", "PUT", "DELETE");
        verifyNoInteractions(userService);
    }

    @Test
    void unsupportedMethodOnTheCollectionReturns405WithAllowHeader() {
        MvcTestResult result = mvc.delete().uri("/api/v1/users").exchange();

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "Method 'DELETE' is not supported.");
        assertThat(allowedMethods(result)).containsExactlyInAnyOrder("GET", "POST");
        verifyNoInteractions(userService);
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

    /** Checks status, content type, detail and that the body contains nothing internal or sensitive. */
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
        assertThat(problem).containsEntry("status", status.value()).containsEntry("detail", detail);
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

    private static String body(String name, String email) {
        return "{\"name\":\"" + name + "\",\"email\":\"" + email + "\"}";
    }

    private static UserResponse response(long id, String name, String email) {
        return new UserResponse(id, name, email, CREATED, UPDATED);
    }

    /** A well-formed address of the given length: a 64-character local part and a domain of short labels. */
    static String emailOfLength(int length) {
        StringBuilder domain = new StringBuilder();
        int domainLength = length - 65;
        while (domain.length() < domainLength) {
            int remaining = domainLength - domain.length();
            if (!domain.isEmpty()) {
                domain.append('.');
                remaining--;
            }
            domain.append("d".repeat(Math.min(remaining, 50)));
        }
        return "l".repeat(64) + "@" + domain;
    }
}
