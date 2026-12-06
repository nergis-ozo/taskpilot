package com.taskpilot.exception;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ElementKind;
import jakarta.validation.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Turns every exception from the web layer into an RFC 9457 problem response.
 * Responses never carry exception messages, SQL, class names or rejected
 * values: details are fixed texts, and the only dynamic parts are field names
 * and Bean Validation messages. Spring MVC's texts are kept only where they
 * name no client input (wrong method, missing parameter); unknown URLs and
 * unsupported media types get fixed texts.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    static final String VALIDATION_FAILED = "Request validation failed";
    static final String INVALID_BODY = "Request body is invalid";
    static final String UNREADABLE_BODY = "Malformed or unreadable request body";
    static final String INVALID_PARAMETER = "Request parameter is invalid";
    static final String EMAIL_IN_USE = "Email already in use";
    static final String DATA_CONFLICT = "The request conflicts with existing data";
    static final String UNEXPECTED_ERROR = "An unexpected error occurred";
    static final String RESOURCE_NOT_FOUND = "Resource not found";
    static final String UNSUPPORTED_MEDIA_TYPE = "Unsupported media type";

    /** Logged instead of the raw path when no route pattern matched the request. */
    private static final String UNMATCHED_ROUTE = "[unmatched route]";

    private static final String UNKNOWN_FIELD = "Unknown field";
    private static final String INVALID_VALUE = "Invalid value";

    /** MySQL reports the unique key qualified with its table name. */
    private static final Set<String> EMAIL_CONSTRAINT_NAMES = Set.of("uk_users_email", "users.uk_users_email");

    private static final int MAX_CAUSE_DEPTH = 10;
    private static final int MAX_LOGGED_VALUE_LENGTH = 200;

    private static final Comparator<FieldErrorDetail> ERROR_ORDER = Comparator
            .comparing(FieldErrorDetail::field, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(FieldErrorDetail::message, Comparator.nullsFirst(Comparator.naturalOrder()));

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<Object> handleResourceNotFound(ResourceNotFoundException ex, WebRequest request) {
        return problem(ex, new HttpHeaders(), HttpStatus.NOT_FOUND, ex.getMessage(), null, request);
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<Object> handleConflict(ConflictException ex, WebRequest request) {
        return problem(ex, new HttpHeaders(), HttpStatus.CONFLICT, ex.getMessage(), null, request);
    }

    /** Same response as a parameter of the wrong type: the parameter name, never its value. */
    @ExceptionHandler(InvalidRequestParameterException.class)
    public ResponseEntity<Object> handleInvalidRequestParameter(
            InvalidRequestParameterException ex, WebRequest request) {
        List<FieldErrorDetail> errors = List.of(new FieldErrorDetail(ex.getParameterName(), INVALID_VALUE));
        return problem(ex, new HttpHeaders(), HttpStatus.BAD_REQUEST, INVALID_PARAMETER, errors, request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Object> handleConstraintViolation(ConstraintViolationException ex, WebRequest request) {
        List<FieldErrorDetail> errors = ex.getConstraintViolations().stream()
                .map(violation -> new FieldErrorDetail(fieldOf(violation.getPropertyPath()), violation.getMessage()))
                .toList();
        return problem(ex, new HttpHeaders(), HttpStatus.BAD_REQUEST, VALIDATION_FAILED, errors, request);
    }

    /**
     * The email conflict is recognized only from Hibernate's constraint
     * metadata (kind and name), never from the database message text.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleDataIntegrityViolation(DataIntegrityViolationException ex, WebRequest request) {
        String detail = violatesEmailConstraint(ex) ? EMAIL_IN_USE : DATA_CONFLICT;
        return problem(ex, new HttpHeaders(), HttpStatus.CONFLICT, detail, null, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        return handleExceptionInternal(ex, null, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldErrorDetail> errors = ex.getBindingResult().getAllErrors().stream()
                .map(error -> toFieldError(error, null))
                .toList();
        return problem(ex, headers, status, VALIDATION_FAILED, errors, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldErrorDetail> errors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            String parameterName = result.getMethodParameter().getParameterName();
            if (result instanceof ParameterErrors parameterErrors) {
                parameterErrors.getAllErrors().forEach(error -> errors.add(toFieldError(error, parameterName)));
            } else {
                result.getResolvableErrors()
                        .forEach(error -> errors.add(new FieldErrorDetail(parameterName, error.getDefaultMessage())));
            }
        }
        ex.getCrossParameterValidationResults()
                .forEach(error -> errors.add(new FieldErrorDetail(null, error.getDefaultMessage())));
        return problem(ex, headers, status, VALIDATION_FAILED, errors, request);
    }

    /**
     * Reports which field is wrong and why, using Jackson's field path. Jackson's
     * own message is never used, because it contains class names and values.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        JacksonException jacksonException = findCause(ex, JacksonException.class);
        if (jacksonException instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
            String message = mismatch instanceof UnrecognizedPropertyException
                    ? UNKNOWN_FIELD
                    : allowedValuesOrInvalid(mismatch.getTargetType());
            List<FieldErrorDetail> errors = List.of(new FieldErrorDetail(fieldOf(mismatch.getPath()), message));
            return problem(ex, headers, status, INVALID_BODY, errors, request);
        }
        return problem(ex, headers, status, UNREADABLE_BODY, null, request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String field = ex instanceof MethodArgumentTypeMismatchException argumentMismatch
                ? argumentMismatch.getName()
                : ex.getPropertyName();
        List<FieldErrorDetail> errors =
                List.of(new FieldErrorDetail(field, allowedValuesOrInvalid(ex.getRequiredType())));
        return problem(ex, headers, status, INVALID_PARAMETER, errors, request);
    }

    /** Spring's own text repeats the request path, so a fixed text is used instead. */
    @Override
    protected ResponseEntity<Object> handleNoResourceFoundException(
            NoResourceFoundException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return problem(ex, headers, status, RESOURCE_NOT_FOUND, null, request);
    }

    /** Raised instead of the above when static resource handling is disabled. */
    @Override
    protected ResponseEntity<Object> handleNoHandlerFoundException(
            NoHandlerFoundException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return problem(ex, headers, status, RESOURCE_NOT_FOUND, null, request);
    }

    /**
     * Spring's own text repeats the request's Content-Type header. The
     * {@code Accept} header listing the supported types is kept.
     */
    @Override
    protected ResponseEntity<Object> handleHttpMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return problem(ex, headers, status, UNSUPPORTED_MEDIA_TYPE, null, request);
    }

    /**
     * Every response passes through here. Server errors, including those that
     * Spring MVC raises itself, get a fixed body and are logged safely.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        Object safeBody = body;
        if (statusCode.is5xxServerError()) {
            logUnexpected(ex, request);
            safeBody = ProblemDetail.forStatusAndDetail(statusCode, UNEXPECTED_ERROR);
        }
        return super.handleExceptionInternal(ex, safeBody, headers, statusCode, request);
    }

    private ResponseEntity<Object> problem(Exception ex, HttpHeaders headers, HttpStatusCode status, String detail,
            List<FieldErrorDetail> errors, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        if (errors != null) {
            body.setProperty("errors", errors.stream().sorted(ERROR_ORDER).toList());
        }
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    private static FieldErrorDetail toFieldError(ObjectError error, String fallbackField) {
        String field = error instanceof FieldError fieldError ? fieldError.getField() : fallbackField;
        return new FieldErrorDetail(field, error.getDefaultMessage());
    }

    /** Lists the constant names of an enum type; any other type gets a generic message. */
    private static String allowedValuesOrInvalid(Class<?> targetType) {
        if (targetType == null || !targetType.isEnum()) {
            return INVALID_VALUE;
        }
        return Arrays.stream(targetType.getEnumConstants())
                .map(constant -> ((Enum<?>) constant).name())
                .collect(Collectors.joining(", ", "must be one of: ", ""));
    }

    private static boolean violatesEmailConstraint(Throwable ex) {
        var violation = findCause(ex, org.hibernate.exception.ConstraintViolationException.class);
        return violation != null
                && violation.getKind() == ConstraintKind.UNIQUE
                && violation.getConstraintName() != null
                && EMAIL_CONSTRAINT_NAMES.contains(violation.getConstraintName().toLowerCase(Locale.ROOT));
    }

    /** Field path such as {@code assignee.id} or {@code tags[1]}. */
    private static String fieldOf(List<JacksonException.Reference> path) {
        StringBuilder field = new StringBuilder();
        for (JacksonException.Reference reference : path) {
            if (reference.getPropertyName() != null) {
                if (!field.isEmpty()) {
                    field.append('.');
                }
                field.append(reference.getPropertyName());
            } else if (reference.getIndex() >= 0) {
                field.append('[').append(reference.getIndex()).append(']');
            }
        }
        return field.toString();
    }

    /** Bean Validation path without method nodes, e.g. {@code email} or {@code id}. */
    private static String fieldOf(Path propertyPath) {
        List<Path.Node> nodes = new ArrayList<>();
        propertyPath.forEach(nodes::add);
        StringJoiner field = new StringJoiner(".");
        for (int i = 0; i < nodes.size(); i++) {
            Path.Node node = nodes.get(i);
            boolean isLast = i == nodes.size() - 1;
            ElementKind kind = node.getKind();
            boolean isMethodNode = kind == ElementKind.METHOD || kind == ElementKind.CONSTRUCTOR
                    || kind == ElementKind.CROSS_PARAMETER || kind == ElementKind.RETURN_VALUE;
            boolean isEnclosingParameter = kind == ElementKind.PARAMETER && !isLast;
            if (!isMethodNode && !isEnclosingParameter && node.getName() != null && !node.getName().isEmpty()) {
                field.add(node.getName());
            }
        }
        return field.length() == 0 ? null : field.toString();
    }

    private static <T extends Throwable> T findCause(Throwable ex, Class<T> type) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = ex; cause != null && visited.size() < MAX_CAUSE_DEPTH && visited.add(cause);
                cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return type.cast(cause);
            }
        }
        return null;
    }

    /**
     * Logs the HTTP method, the matched route pattern (e.g. {@code /users/{id}})
     * and the exception chain as class names with their throwing location.
     * The raw path, query string, exception messages, request bodies and
     * headers are never logged, because they may contain user input,
     * credentials or SQL with values.
     */
    private static void logUnexpected(Exception ex, WebRequest request) {
        String method = "UNKNOWN";
        if (request instanceof ServletWebRequest servletRequest) {
            HttpServletRequest httpRequest = servletRequest.getRequest();
            method = sanitize(httpRequest.getMethod());
        }
        LOG.error("Unexpected error while handling {} {}: {}", method, routeOf(request), describeChain(ex));
    }

    /** The route pattern Spring MVC matched, or a fixed text when none matched. */
    private static String routeOf(WebRequest request) {
        Object pattern = request.getAttribute(
                HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return pattern == null ? UNMATCHED_ROUTE : sanitize(pattern.toString());
    }

    private static String describeChain(Throwable ex) {
        StringJoiner chain = new StringJoiner(" <- caused by ");
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = ex; cause != null && visited.size() < MAX_CAUSE_DEPTH && visited.add(cause);
                cause = cause.getCause()) {
            StackTraceElement[] trace = cause.getStackTrace();
            chain.add(trace.length == 0
                    ? cause.getClass().getName()
                    : cause.getClass().getName() + " at " + trace[0]);
        }
        return chain.toString();
    }

    /** Removes control characters (log injection) and limits the length. */
    private static String sanitize(String value) {
        if (value == null) {
            return "UNKNOWN";
        }
        String cleaned = value.codePoints()
                .map(codePoint -> Character.isISOControl(codePoint) ? '_' : codePoint)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
                .toString();
        return cleaned.length() <= MAX_LOGGED_VALUE_LENGTH
                ? cleaned
                : cleaned.substring(0, MAX_LOGGED_VALUE_LENGTH) + "...";
    }
}
