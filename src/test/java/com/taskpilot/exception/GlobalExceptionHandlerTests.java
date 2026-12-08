package com.taskpilot.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.domain.TaskStatus;
import com.taskpilot.dto.PageResponse;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.i18n.FixedLocaleResolver;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Verifies the error responses of {@link GlobalExceptionHandler} through a
 * test-only controller. The controller is a nested class of this test, so
 * Spring Boot's test type filter keeps it out of every component scan; it is
 * registered here only through {@code @Import}. The slice is limited to that
 * controller, so production controllers and their services stay out.
 */
@WebMvcTest(controllers = GlobalExceptionHandlerTests.ProbeController.class)
@Import(GlobalExceptionHandlerTests.ProbeController.class)
@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTests {

    /** Synthetic sensitive value. It must never appear in a response or in the log. */
    static final String SECRET = "Canary-7Q4Z-Secret";

    private static final Set<String> PROBLEM_PROPERTIES =
            Set.of("type", "title", "status", "detail", "instance", "errors");

    private static final List<String> FORBIDDEN_RESPONSE_FRAGMENTS = List.of(
            SECRET, "com.taskpilot", "tools.jackson", "org.hibernate", "org.springframework", "java.",
            "jakarta.", "Exception", "SQL", "insert into", "select ", "Duplicate entry", "\tat ", "trace");

    private static final String VALID_BODY_FIELDS = "\"name\":\"Ana\",\"email\":\"ana@example.com\"";

    private static final List<Map<String, Object>> PROBE_VALIDATION_ERRORS = List.of(
            error("email", "must be a well-formed email address"),
            error("name", "must not be blank"),
            error("name", "size must be between 2 and 100"));

    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    private static Locale originalDefaultLocale;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private ApplicationContext context;

    /** Controlled Turkish JVM locale, independent of the machine running the build. */
    @BeforeAll
    static void useTurkishJvmLocale() {
        originalDefaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    }

    @AfterAll
    static void restoreJvmLocale() {
        Locale.setDefault(originalDefaultLocale);
    }

    /** The captured output accumulates across tests; each test checks only its own part. */
    private int outputStart;

    @BeforeEach
    void markOutputStart(CapturedOutput output) {
        outputStart = output.getAll().length();
    }

    @AfterEach
    void sensitiveValuesAreNeverLogged(CapturedOutput output) {
        assertThat(ownOutput(output)).doesNotContain(SECRET);
    }

    @Test
    void resourceNotFoundReturns404WithResourceNameAndId() {
        MvcTestResult result = mvc.get().uri("/test-probe/users/5").exchange();

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.NOT_FOUND, "/test-probe/users/5", "User with id 5 not found");
        assertThat(problem).doesNotContainKey("errors");
    }

    @Test
    void conflictReturns409WithTheServiceMessage() {
        MvcTestResult result = mvc.post().uri("/test-probe/conflicts").exchange();

        Map<String, Object> problem = assertProblem(result, HttpStatus.CONFLICT, "/test-probe/conflicts", "Probe conflict");
        assertThat(problem).doesNotContainKey("errors");
    }

    @Test
    void invalidRequestBodyReturnsSortedFieldErrorsWithoutRejectedValues() {
        MvcTestResult result = postJson("/test-probe/bodies", "{\"name\":\" \",\"email\":\"" + SECRET + "\"}");

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.BAD_REQUEST, "/test-probe/bodies", "Request validation failed");
        assertThat(problem.get("errors")).isEqualTo(PROBE_VALIDATION_ERRORS);
    }

    @Test
    void invalidPathParameterReturnsFieldError() {
        MvcTestResult result = mvc.get().uri("/test-probe/items/0").exchange();

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.BAD_REQUEST, "/test-probe/items/0", "Request validation failed");
        assertThat(problem.get("errors")).isEqualTo(List.of(error("id", "must be greater than 0")));
    }

    @Test
    void constraintViolationExceptionReturnsFieldErrors() {
        MvcTestResult result = mvc.post().uri("/test-probe/constraint-violations").exchange();

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.BAD_REQUEST, "/test-probe/constraint-violations", "Request validation failed");
        assertThat(problem.get("errors")).isEqualTo(PROBE_VALIDATION_ERRORS);
    }

    @Test
    void malformedJsonReturns400WithoutFieldErrors() {
        MvcTestResult result = postJson("/test-probe/bodies", "{\"name\":\"" + SECRET);

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.BAD_REQUEST, "/test-probe/bodies", "Malformed or unreadable request body");
        assertThat(problem).doesNotContainKey("errors");
    }

    @Test
    void missingRequestBodyReturns400WithoutFieldErrors() {
        MvcTestResult result = postJson("/test-probe/bodies", "");

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.BAD_REQUEST, "/test-probe/bodies", "Malformed or unreadable request body");
        assertThat(problem).doesNotContainKey("errors");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"" + SECRET + "\"", "null"})
    void unknownStatusFieldIsRejectedWhateverItsValue(String statusValue) {
        MvcTestResult result =
                postJson("/test-probe/bodies", "{" + VALID_BODY_FIELDS + ",\"status\":" + statusValue + "}");

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.BAD_REQUEST, "/test-probe/bodies", "Request body is invalid");
        assertThat(problem.get("errors")).isEqualTo(List.of(error("status", "Unknown field")));
    }

    @Test
    void invalidEnumValueInBodyListsTheAllowedValues() {
        MvcTestResult result = mvc.put().uri("/test-probe/statuses")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + SECRET + "\"}")
                .exchange();

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.BAD_REQUEST, "/test-probe/statuses", "Request body is invalid");
        assertThat(problem.get("errors"))
                .isEqualTo(List.of(error("status", "must be one of: TODO, IN_PROGRESS, DONE")));
    }

    @Test
    void wrongValueTypeInBodyReturnsFieldError() {
        MvcTestResult result = postJson("/test-probe/bodies", "{" + VALID_BODY_FIELDS + ",\"count\":\"" + SECRET + "\"}");

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.BAD_REQUEST, "/test-probe/bodies", "Request body is invalid");
        assertThat(problem.get("errors")).isEqualTo(List.of(error("count", "Invalid value")));
    }

    @Test
    void nonNumericPathIdReturnsFieldError() {
        MvcTestResult result = mvc.get().uri("/test-probe/items/{id}", SECRET).exchange();

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.BAD_REQUEST, "/test-probe/items/" + SECRET, "Request parameter is invalid", false);
        assertThat(problem.get("errors")).isEqualTo(List.of(error("id", "Invalid value")));
    }

    @Test
    void invalidEnumQueryParameterListsTheAllowedValues() {
        MvcTestResult result = mvc.get().uri("/test-probe/search?priority={priority}&term=x", SECRET).exchange();

        Map<String, Object> problem =
                assertProblem(result, HttpStatus.BAD_REQUEST, "/test-probe/search", "Request parameter is invalid");
        assertThat(problem.get("errors")).isEqualTo(List.of(error("priority", "must be one of: LOW, HIGH")));
    }

    @Test
    void missingRequestParameterReturns400() {
        MvcTestResult result = mvc.get().uri("/test-probe/search?priority=LOW").exchange();

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.BAD_REQUEST, "/test-probe/search", "Required parameter 'term' is not present.");
        assertThat(problem).doesNotContainKey("errors");
    }

    @Test
    void unknownUrlReturns404() {
        MvcTestResult result = mvc.get().uri("/test-probe/unknown").exchange();

        assertProblem(result, HttpStatus.NOT_FOUND, "/test-probe/unknown", "Resource not found");
    }

    /** Known limitation: a value placed in the path still appears in {@code instance}; never in {@code detail}. */
    @Test
    void unknownUrlDoesNotEchoPathOrQueryValuesInTheDetail() {
        MvcTestResult result = mvc.get().uri("/test-probe/unknown/{value}?token={token}", SECRET, SECRET).exchange();

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.NOT_FOUND, "/test-probe/unknown/" + SECRET, "Resource not found", false);
        assertThat(problem.get("instance")).asString().doesNotContain("?").doesNotContain("token");
    }

    @Test
    void noHandlerFoundReturnsTheSameFixedDetail() {
        GlobalExceptionHandler handler = context.getBean(GlobalExceptionHandler.class);
        NoHandlerFoundException exception =
                new NoHandlerFoundException("GET", "/test-probe/unknown/" + SECRET, new HttpHeaders());

        ResponseEntity<Object> response = handler.handleNoHandlerFoundException(exception, new HttpHeaders(),
                HttpStatus.NOT_FOUND, servletRequest("GET", "/test-probe/unknown/" + SECRET));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class,
                problem -> assertThat(problem.getDetail()).isEqualTo("Resource not found"));
    }

    @Test
    void unsupportedHttpMethodReturns405WithAllowHeader() {
        MvcTestResult result = mvc.delete().uri("/test-probe/conflicts").exchange();

        assertProblem(result, HttpStatus.METHOD_NOT_ALLOWED, "/test-probe/conflicts", "Method 'DELETE' is not supported.");
        assertThat(result.getResponse().getHeader(HttpHeaders.ALLOW)).isEqualTo("POST");
    }

    @Test
    void unsupportedMediaTypeReturns415WithAcceptHeader() {
        MvcTestResult result = mvc.post().uri("/test-probe/bodies")
                .contentType(MediaType.TEXT_PLAIN)
                .content(SECRET)
                .exchange();

        assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "/test-probe/bodies", "Unsupported media type");
        assertThat(result.getResponse().getHeader(HttpHeaders.ACCEPT)).contains(MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    void unsupportedMediaTypeDoesNotEchoTheContentTypeHeader() {
        MvcTestResult result = mvc.post().uri("/test-probe/bodies")
                .contentType(new MediaType("text", "plain", Map.of("token", SECRET)))
                .content("x")
                .exchange();

        assertProblem(result, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "/test-probe/bodies", "Unsupported media type");
        assertThat(result.getResponse().getHeader(HttpHeaders.ACCEPT)).contains(MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    void emailConstraintViolationReturnsEmailConflict() {
        MvcTestResult result = mvc.get().uri("/test-probe/data-integrity/email").exchange();

        assertProblem(result, HttpStatus.CONFLICT, "/test-probe/data-integrity/email", "Email already in use");
    }

    @Test
    void constraintNameInTheMessageAloneIsNotAnEmailConflict() {
        MvcTestResult result = mvc.get().uri("/test-probe/data-integrity/email-message-only").exchange();

        assertProblem(result, HttpStatus.CONFLICT, "/test-probe/data-integrity/email-message-only",
                "The request conflicts with existing data");
    }

    @ParameterizedTest
    @ValueSource(strings = {"foreign-key", "check", "similar-unique"})
    void otherConstraintViolationsReturnGenericConflict(String scenario) {
        MvcTestResult result = mvc.get().uri("/test-probe/data-integrity/{scenario}", scenario).exchange();

        assertProblem(result, HttpStatus.CONFLICT, "/test-probe/data-integrity/" + scenario,
                "The request conflicts with existing data");
    }

    @Test
    void unexpectedErrorReturnsGeneric500AndIsLoggedWithoutSensitiveData(CapturedOutput output) {
        MvcTestResult result = mvc.post().uri("/test-probe/failures?token={token}", SECRET)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"" + SECRET + "\"}")
                .exchange();

        Map<String, Object> problem = assertProblem(
                result, HttpStatus.INTERNAL_SERVER_ERROR, "/test-probe/failures", "An unexpected error occurred");
        assertThat(problem).doesNotContainKey("errors");
        assertThat(ownOutput(output))
                .contains("ERROR")
                .contains("Unexpected error while handling POST /test-probe/failures")
                .contains("java.lang.IllegalStateException")
                .contains("java.lang.IllegalArgumentException")
                .contains("ProbeController.fail")
                .doesNotContain(SECRET)
                .doesNotContain("token=")
                .doesNotContain("password")
                .doesNotContain("Processing failed")
                .doesNotContain("select * from");
    }

    @Test
    void unexpectedErrorLogsTheMatchedRoutePatternInsteadOfThePath(CapturedOutput output) {
        MvcTestResult result = mvc.post().uri("/test-probe/failures/{token}?apiKey={apiKey}", SECRET, SECRET).exchange();

        assertProblem(result, HttpStatus.INTERNAL_SERVER_ERROR, "/test-probe/failures/" + SECRET,
                "An unexpected error occurred", false);
        assertThat(ownOutput(output))
                .contains("Unexpected error while handling POST /test-probe/failures/{token}: "
                        + "java.lang.IllegalStateException")
                .doesNotContain(SECRET)
                .doesNotContain("apiKey");
    }

    @Test
    void unexpectedErrorWithoutMatchedRouteLogsAFixedFallback(CapturedOutput output) {
        GlobalExceptionHandler handler = context.getBean(GlobalExceptionHandler.class);
        ServletWebRequest request = servletRequest("GET", "/raw/" + SECRET);
        ((MockHttpServletRequest) request.getRequest()).setQueryString("token=" + SECRET);

        ResponseEntity<Object> response = handler.handleUnexpected(new IllegalStateException(SECRET), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class,
                problem -> assertThat(problem.getDetail()).isEqualTo("An unexpected error occurred"));
        assertThat(ownOutput(output))
                .contains("Unexpected error while handling GET [unmatched route]: java.lang.IllegalStateException")
                .doesNotContain(SECRET)
                .doesNotContain("/raw")
                .doesNotContain("token");
    }

    @Test
    void serverErrorsRaisedBySpringMvcAreAlsoGeneric(CapturedOutput output) {
        MvcTestResult result = mvc.get().uri("/test-probe/missing-path-variable").exchange();

        assertProblem(result, HttpStatus.INTERNAL_SERVER_ERROR, "/test-probe/missing-path-variable",
                "An unexpected error occurred");
        assertThat(ownOutput(output))
                .contains("Unexpected error while handling GET /test-probe/missing-path-variable")
                .contains("org.springframework.web.bind.MissingPathVariableException");
    }

    @Test
    void pageResponseIsSerializedWithExactlyFiveFields() {
        MvcTestResult result = mvc.get().uri("/test-probe/page").exchange();

        MockHttpServletResponse response = result.getResponse();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        assertThat(MediaType.parseMediaType(response.getContentType()).equalsTypeAndSubtype(MediaType.APPLICATION_JSON))
                .isTrue();
        assertThat(readJson(response)).isEqualTo(Map.of(
                "content", List.of(Map.of("id", 3, "name", "c"), Map.of("id", 4, "name", "d")),
                "page", 1,
                "size", 2,
                "totalElements", 5,
                "totalPages", 3));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"tr-TR", "en-US"})
    void validationMessagesStayEnglishWhateverTheAcceptLanguage(String acceptLanguage) {
        assertThat(Locale.getDefault()).isEqualTo(Locale.forLanguageTag("tr-TR"));
        var request = mvc.post().uri("/test-probe/bodies")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\" \",\"email\":\"" + SECRET + "\"}");
        if (acceptLanguage != null) {
            request.header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
        } else {
            // Without the header, a servlet container reports the server's default locale.
            request.locale(Locale.getDefault());
        }

        Map<String, Object> problem =
                assertProblem(request.exchange(), HttpStatus.BAD_REQUEST, "/test-probe/bodies", "Request validation failed");
        assertThat(problem.get("errors")).isEqualTo(PROBE_VALIDATION_ERRORS);
    }

    @Test
    void localeResolverIsFixedToEnglish() {
        LocaleResolver localeResolver =
                context.getBean(DispatcherServlet.LOCALE_RESOLVER_BEAN_NAME, LocaleResolver.class);
        MockHttpServletRequest turkishRequest = new MockHttpServletRequest();
        turkishRequest.addHeader(HttpHeaders.ACCEPT_LANGUAGE, "tr-TR");

        assertThat(localeResolver).isInstanceOf(FixedLocaleResolver.class);
        assertThat(localeResolver.resolveLocale(turkishRequest)).isEqualTo(Locale.ENGLISH);
    }

    @Test
    void webLayerTestRunsWithoutADatabase() {
        assertThat(context.getBeanNamesForType(DataSource.class)).isEmpty();
        assertThat(context.getBeanNamesForType(GlobalExceptionHandler.class)).hasSize(1);
    }

    private String ownOutput(CapturedOutput output) {
        return output.getAll().substring(outputStart);
    }

    private static ServletWebRequest servletRequest(String method, String path) {
        return new ServletWebRequest(new MockHttpServletRequest(method, path));
    }

    private MvcTestResult postJson(String path, String json) {
        return mvc.post().uri(path).contentType(MediaType.APPLICATION_JSON).content(json).exchange();
    }

    private Map<String, Object> assertProblem(MvcTestResult result, HttpStatus status, String path, String detail) {
        return assertProblem(result, status, path, detail, true);
    }

    /**
     * Checks the status, the problem+json content type, the standard fields and
     * that nothing internal or sensitive is in the body. {@code pathIsSafe} is
     * false only when the request path itself carries the synthetic secret.
     */
    private Map<String, Object> assertProblem(
            MvcTestResult result, HttpStatus status, String path, String detail, boolean pathIsSafe) {
        MockHttpServletResponse response = result.getResponse();
        assertThat(result.getUnresolvedException()).isNull();
        assertThat(response.getStatus()).isEqualTo(status.value());
        assertThat(response.getContentType()).isNotNull();
        assertThat(MediaType.parseMediaType(response.getContentType())
                .equalsTypeAndSubtype(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();

        String body = contentOf(response);
        String checkedBody = pathIsSafe ? body : body.replace(path, "");
        assertThat(FORBIDDEN_RESPONSE_FRAGMENTS).allSatisfy(fragment -> assertThat(checkedBody).doesNotContain(fragment));

        Map<String, Object> problem = jsonMapper.readValue(body, JSON_OBJECT);
        assertThat(PROBLEM_PROPERTIES).containsAll(problem.keySet());
        assertThat(problem)
                .containsEntry("status", status.value())
                .containsEntry("title", status.getReasonPhrase())
                .containsEntry("detail", detail)
                .containsEntry("instance", path);
        return problem;
    }

    private Map<String, Object> readJson(MockHttpServletResponse response) {
        return jsonMapper.readValue(contentOf(response), JSON_OBJECT);
    }

    private static String contentOf(MockHttpServletResponse response) {
        try {
            return response.getContentAsString(StandardCharsets.UTF_8);
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> error(String field, String message) {
        return Map.of("field", field, "message", message);
    }

    record ProbeRequest(@NotBlank @Size(min = 2, max = 100) String name, @NotBlank @Email String email, Integer count) {
    }

    record ProbeStatusRequest(TaskStatus status) {
    }

    record ProbeItem(long id, String name) {
    }

    enum ProbePriority {
        LOW, HIGH
    }

    @RestController
    @RequestMapping("/test-probe")
    static class ProbeController {

        private final Validator validator;

        ProbeController(Validator validator) {
            this.validator = validator;
        }

        @GetMapping("/users/{id}")
        void findUser(@PathVariable Long id) {
            throw new ResourceNotFoundException("User", id);
        }

        @PostMapping("/conflicts")
        void createConflict() {
            throw new ConflictException("Probe conflict");
        }

        @PostMapping("/bodies")
        void acceptBody(@Valid @RequestBody ProbeRequest request) {
        }

        @PutMapping("/statuses")
        void acceptStatus(@RequestBody ProbeStatusRequest request) {
        }

        @GetMapping("/items/{id}")
        void findItem(@PathVariable @Positive Long id) {
        }

        @GetMapping("/search")
        void search(@RequestParam ProbePriority priority, @RequestParam String term) {
        }

        @PostMapping("/constraint-violations")
        void violateConstraints() {
            throw new ConstraintViolationException(validator.validate(new ProbeRequest(" ", SECRET, null)));
        }

        @GetMapping("/data-integrity/{scenario}")
        void violateDataIntegrity(@PathVariable String scenario) {
            throw switch (scenario) {
                case "email" -> withConstraint(ConstraintKind.UNIQUE, "users.uk_users_email");
                case "email-message-only" -> new DataIntegrityViolationException(
                        "Duplicate entry '" + SECRET + "' for key 'users.uk_users_email'",
                        duplicateEntry("users.uk_users_email"));
                case "foreign-key" -> withConstraint(ConstraintKind.FOREIGN_KEY, "fk_projects_owner");
                case "check" -> withConstraint(ConstraintKind.CHECK, "chk_tasks_status");
                case "similar-unique" -> withConstraint(ConstraintKind.UNIQUE, "uk_users_email_archive");
                default -> new IllegalArgumentException("Unknown probe scenario");
            };
        }

        @PostMapping("/failures")
        void fail(@RequestBody(required = false) String body) {
            throw new IllegalStateException("Processing failed for " + SECRET,
                    new IllegalArgumentException("select * from users where token = '" + SECRET + "'"));
        }

        @PostMapping("/failures/{token}")
        void failWithPathValue(@PathVariable String token) {
            throw new IllegalStateException("Processing failed for " + token);
        }

        @GetMapping("/missing-path-variable")
        void missingPathVariable(@PathVariable("absent") String absent) {
        }

        @GetMapping("/page")
        PageResponse<ProbeItem> page() {
            return PageResponse.from(new PageImpl<>(
                    List.of(new ProbeItem(3, "c"), new ProbeItem(4, "d")), PageRequest.of(1, 2), 5));
        }

        private static DataIntegrityViolationException withConstraint(ConstraintKind kind, String constraintName) {
            SQLException sqlException = duplicateEntry(constraintName);
            return new DataIntegrityViolationException(
                    "could not execute statement [" + sqlException.getMessage() + "] [insert into users (email) values ('"
                            + SECRET + "')]",
                    new org.hibernate.exception.ConstraintViolationException(
                            "could not execute statement", sqlException, kind, constraintName));
        }

        private static SQLException duplicateEntry(String constraintName) {
            return new SQLException("Duplicate entry '" + SECRET + "' for key '" + constraintName + "'", "23000", 1062);
        }
    }
}
