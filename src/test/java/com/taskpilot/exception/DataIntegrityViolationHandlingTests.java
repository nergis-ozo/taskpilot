package com.taskpilot.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.User;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.hibernate.exception.ConstraintViolationException.ConstraintKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestReporter;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

/**
 * Feeds real MySQL 8.4 constraint errors into {@link GlobalExceptionHandler}.
 * The email conflict must be recognized from Hibernate's constraint metadata,
 * never from the text of the database message.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class DataIntegrityViolationHandlingTests {

    /** Synthetic sensitive values. They reach the database error but must never reach the response. */
    private static final String SECRET_EMAIL = "canary-7q4z-secret@example.com";
    private static final String SECRET_NAME = "Canary-7Q4Z-Project";

    private static final String GENERIC_CONFLICT = "The request conflicts with existing data";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    /** The captured output accumulates across tests; each test checks only its own part. */
    private int outputStart;

    @BeforeEach
    void markOutputStart(CapturedOutput output) {
        outputStart = output.getAll().length();
    }

    /**
     * The MySQL error text contains the rejected value (for example the
     * duplicate email). It reaches the exception, but never the server log.
     */
    @AfterEach
    void rejectedValuesAreNeverLogged(CapturedOutput output) {
        assertThat(output.getAll().substring(outputStart))
                .doesNotContainIgnoringCase(SECRET_EMAIL)
                .doesNotContain(SECRET_NAME)
                .doesNotContain("Duplicate entry");
    }

    @Test
    void duplicateEmailFromMySqlReturnsEmailConflict(TestReporter reporter) {
        entityManager.persistAndFlush(new User("Ana", SECRET_EMAIL));

        Throwable thrown = catchThrowable(
                () -> userRepository.saveAndFlush(new User("Other Ana", SECRET_EMAIL.toUpperCase(Locale.ROOT))));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(thrown.getMessage()).containsIgnoringCase(SECRET_EMAIL);
        ConstraintViolationException violation = hibernateViolationIn(thrown);
        reporter.publishEntry("mysqlUniqueConstraintName", violation.getConstraintName());
        assertThat(violation.getKind()).isEqualTo(ConstraintKind.UNIQUE);
        assertThat(violation.getConstraintName()).isIn("uk_users_email", "users.uk_users_email");

        assertSafeConflict(handle(thrown), "Email already in use");
    }

    @Test
    void unknownOwnerForeignKeyFromMySqlReturnsGenericConflict(TestReporter reporter) {
        User missingOwner = entityManager.getEntityManager().getReference(User.class, 999_999L);

        Throwable thrown = catchThrowable(
                () -> projectRepository.saveAndFlush(new Project(SECRET_NAME, null, missingOwner)));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        ConstraintViolationException violation = hibernateViolationIn(thrown);
        reporter.publishEntry("mysqlForeignKeyConstraintName", violation.getConstraintName());
        assertThat(violation.getKind()).isEqualTo(ConstraintKind.FOREIGN_KEY);
        assertThat(violation.getConstraintName()).isEqualTo("fk_projects_owner");

        assertSafeConflict(handle(thrown), GENERIC_CONFLICT);
    }

    @Test
    void duplicateEmailWithoutHibernateMetadataReturnsGenericConflict() {
        entityManager.persistAndFlush(new User("Ana", SECRET_EMAIL));
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);

        Throwable thrown = catchThrowable(() -> jdbcTemplate.update(
                "INSERT INTO users (name, email, created_at, updated_at) VALUES (?, ?, ?, ?)",
                "Other Ana", SECRET_EMAIL, now, now));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(thrown.getMessage()).contains("uk_users_email");
        assertThat(findHibernateViolation(thrown)).isNull();

        assertSafeConflict(handle(thrown), GENERIC_CONFLICT);
    }

    private ResponseEntity<Object> handle(Throwable thrown) {
        ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest("POST", "/api/v1/users"));
        return handler.handleDataIntegrityViolation((DataIntegrityViolationException) thrown, request);
    }

    private static void assertSafeConflict(ResponseEntity<Object> response, String expectedDetail) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isInstanceOfSatisfying(ProblemDetail.class, problem -> {
            assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
            assertThat(problem.getDetail()).isEqualTo(expectedDetail);
            assertThat(problem.getProperties()).isNullOrEmpty();
            assertThat(problem.toString())
                    .doesNotContainIgnoringCase(SECRET_EMAIL)
                    .doesNotContain(SECRET_NAME)
                    .doesNotContain("Duplicate entry")
                    .doesNotContain("foreign key")
                    .doesNotContainIgnoringCase("insert into")
                    .doesNotContain("SQL")
                    .doesNotContain("uk_users_email")
                    .doesNotContain("fk_projects_owner");
        });
    }

    private static ConstraintViolationException hibernateViolationIn(Throwable thrown) {
        ConstraintViolationException violation = findHibernateViolation(thrown);
        assertThat(violation).isNotNull();
        return violation;
    }

    private static ConstraintViolationException findHibernateViolation(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                return violation;
            }
        }
        return null;
    }
}
