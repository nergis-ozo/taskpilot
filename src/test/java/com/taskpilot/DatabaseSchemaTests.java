package com.taskpilot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies the schema created by the Flyway migrations, and that MySQL itself
 * enforces its constraints. Each test rolls back its data.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class DatabaseSchemaTests {

    private static final int DUPLICATE_KEY = 1062;
    private static final int PARENT_ROW_IS_REFERENCED = 1451;
    private static final int PARENT_ROW_NOT_FOUND = 1452;
    private static final int CHECK_VIOLATED = 3819;

    private static final long UNKNOWN_ID = 999_999L;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void columnsMatchApprovedSchema() {
        assertThat(query("""
                SELECT CONCAT_WS(' ', CONCAT(TABLE_NAME, '.', COLUMN_NAME), COLUMN_TYPE,
                    IF(IS_NULLABLE = 'YES', 'NULL', 'NOT NULL'), CONCAT('DEFAULT ', COLUMN_DEFAULT))
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users', 'projects', 'tasks')
                """)).containsExactlyInAnyOrder(
                "users.id bigint NOT NULL",
                "users.name varchar(100) NOT NULL",
                "users.email varchar(255) NOT NULL",
                "users.created_at datetime(6) NOT NULL",
                "users.updated_at datetime(6) NOT NULL",
                "projects.id bigint NOT NULL",
                "projects.name varchar(150) NOT NULL",
                "projects.description varchar(2000) NULL",
                "projects.owner_id bigint NOT NULL",
                "projects.created_at datetime(6) NOT NULL",
                "projects.updated_at datetime(6) NOT NULL",
                "tasks.id bigint NOT NULL",
                "tasks.title varchar(200) NOT NULL",
                "tasks.description varchar(5000) NULL",
                "tasks.status varchar(20) NOT NULL",
                "tasks.project_id bigint NOT NULL",
                "tasks.assignee_id bigint NULL",
                "tasks.created_at datetime(6) NOT NULL",
                "tasks.updated_at datetime(6) NOT NULL");
    }

    @Test
    void tablesAndTextColumnsUseUtf8mb4() {
        assertThat(query("""
                SELECT CONCAT_WS(' ', TABLE_NAME, TABLE_COLLATION)
                FROM information_schema.TABLES
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users', 'projects', 'tasks')
                """)).containsExactlyInAnyOrder(
                "users utf8mb4_0900_ai_ci",
                "projects utf8mb4_0900_ai_ci",
                "tasks utf8mb4_0900_ai_ci");

        assertThat(query("""
                SELECT CONCAT_WS(' ', CONCAT(TABLE_NAME, '.', COLUMN_NAME), CHARACTER_SET_NAME, COLLATION_NAME)
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users', 'projects', 'tasks')
                    AND CHARACTER_SET_NAME IS NOT NULL
                """)).containsExactlyInAnyOrder(
                "users.name utf8mb4 utf8mb4_0900_ai_ci",
                "users.email utf8mb4 utf8mb4_0900_ai_ci",
                "projects.name utf8mb4 utf8mb4_0900_ai_ci",
                "projects.description utf8mb4 utf8mb4_0900_ai_ci",
                "tasks.title utf8mb4 utf8mb4_0900_ai_ci",
                "tasks.description utf8mb4 utf8mb4_0900_ai_ci",
                "tasks.status utf8mb4 utf8mb4_0900_ai_ci");
    }

    @ParameterizedTest
    @CsvSource({"users, name", "projects, name", "projects, description", "tasks, title", "tasks, description"})
    void storesTurkishCharactersAndEmojiWithoutLoss(String table, String column) {
        String text = "ğ ş ı İ ö ü ç 🚀";
        insertTask("TODO", insertProject(insertUser("owner@example.com")), null);

        jdbcTemplate.update("UPDATE " + table + " SET " + column + " = ?", text);

        assertThat(query("SELECT " + column + " FROM " + table)).containsExactly(text);
    }

    @Test
    void primaryKeysAreAutoIncrementedIds() {
        assertThat(query("""
                SELECT CONCAT_WS(' ', CONCAT(TABLE_NAME, '.', COLUMN_NAME), EXTRA)
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users', 'projects', 'tasks')
                    AND COLUMN_KEY = 'PRI'
                """)).containsExactlyInAnyOrder(
                "users.id auto_increment",
                "projects.id auto_increment",
                "tasks.id auto_increment");
    }

    @Test
    void indexesMatchApprovedSchema() {
        assertThat(query("""
                SELECT CONCAT(TABLE_NAME, '.', INDEX_NAME, IF(NON_UNIQUE = 0, ' UNIQUE', ''),
                    ' (', GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX), ')')
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users', 'projects', 'tasks')
                GROUP BY TABLE_NAME, INDEX_NAME, NON_UNIQUE
                """)).containsExactlyInAnyOrder(
                "users.PRIMARY UNIQUE (id)",
                "users.uk_users_email UNIQUE (email)",
                "projects.PRIMARY UNIQUE (id)",
                "projects.idx_projects_owner_id (owner_id)",
                "tasks.PRIMARY UNIQUE (id)",
                "tasks.idx_tasks_project_id (project_id)",
                "tasks.idx_tasks_assignee_id (assignee_id)",
                "tasks.idx_tasks_project_id_status (project_id,status)");
    }

    @Test
    void foreignKeysRestrictDeletion() {
        assertThat(query("""
                SELECT CONCAT(k.CONSTRAINT_NAME, ' ', k.TABLE_NAME, '.', k.COLUMN_NAME, ' -> ',
                    k.REFERENCED_TABLE_NAME, '.', k.REFERENCED_COLUMN_NAME, ' ', r.DELETE_RULE)
                FROM information_schema.KEY_COLUMN_USAGE k
                JOIN information_schema.REFERENTIAL_CONSTRAINTS r
                    ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME
                WHERE k.TABLE_SCHEMA = DATABASE()
                """)).containsExactlyInAnyOrder(
                "fk_projects_owner projects.owner_id -> users.id RESTRICT",
                "fk_tasks_project tasks.project_id -> projects.id RESTRICT",
                "fk_tasks_assignee tasks.assignee_id -> users.id RESTRICT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"TODO", "IN_PROGRESS", "DONE"})
    void acceptsUnassignedTaskWithApprovedStatus(String status) {
        long taskId = insertTask(status, insertProject(insertUser("owner@example.com")), null);

        assertThat(jdbcTemplate.queryForMap("SELECT status, assignee_id FROM tasks WHERE id = ?", taskId))
                .containsEntry("status", status)
                .containsEntry("assignee_id", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jose@example.com", "JOSE@Example.com", "josé@example.com"})
    void rejectsEquivalentEmail(String email) {
        insertUser("jose@example.com");

        assertRejected(DUPLICATE_KEY, "uk_users_email", () -> insertUser(email));
    }

    @ParameterizedTest
    @ValueSource(strings = {"FOO", "todo", ""})
    void rejectsUnapprovedStatus(String status) {
        long projectId = insertProject(insertUser("owner@example.com"));

        assertRejected(CHECK_VIOLATED, "chk_tasks_status", () -> insertTask(status, projectId, null));
    }

    @Test
    void rejectsProjectWithUnknownOwner() {
        assertRejected(PARENT_ROW_NOT_FOUND, "fk_projects_owner", () -> insertProject(UNKNOWN_ID));
    }

    @Test
    void rejectsTaskWithUnknownProject() {
        assertRejected(PARENT_ROW_NOT_FOUND, "fk_tasks_project", () -> insertTask("TODO", UNKNOWN_ID, null));
    }

    @Test
    void rejectsTaskWithUnknownAssignee() {
        long projectId = insertProject(insertUser("owner@example.com"));

        assertRejected(PARENT_ROW_NOT_FOUND, "fk_tasks_assignee", () -> insertTask("TODO", projectId, UNKNOWN_ID));
    }

    @Test
    void rejectsDeletingProjectOwner() {
        long ownerId = insertUser("owner@example.com");
        insertProject(ownerId);

        assertRejected(PARENT_ROW_IS_REFERENCED, "fk_projects_owner",
                () -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", ownerId));
    }

    @Test
    void rejectsDeletingTaskAssignee() {
        long projectId = insertProject(insertUser("owner@example.com"));
        long assigneeId = insertUser("assignee@example.com");
        insertTask("TODO", projectId, assigneeId);

        assertRejected(PARENT_ROW_IS_REFERENCED, "fk_tasks_assignee",
                () -> jdbcTemplate.update("DELETE FROM users WHERE id = ?", assigneeId));
    }

    @Test
    void rejectsDeletingProjectWithTasks() {
        long projectId = insertProject(insertUser("owner@example.com"));
        insertTask("TODO", projectId, null);

        assertRejected(PARENT_ROW_IS_REFERENCED, "fk_tasks_project",
                () -> jdbcTemplate.update("DELETE FROM projects WHERE id = ?", projectId));
    }

    private List<String> query(String sql) {
        return jdbcTemplate.queryForList(sql, String.class);
    }

    private long insertUser(String email) {
        return insert("""
                INSERT INTO users (name, email, created_at, updated_at)
                VALUES ('Test user', ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, email);
    }

    private long insertProject(long ownerId) {
        return insert("""
                INSERT INTO projects (name, owner_id, created_at, updated_at)
                VALUES ('Test project', ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, ownerId);
    }

    private long insertTask(String status, long projectId, Long assigneeId) {
        return insert("""
                INSERT INTO tasks (title, status, project_id, assignee_id, created_at, updated_at)
                VALUES ('Test task', ?, ?, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """, status, projectId, assigneeId);
    }

    /** The test transaction keeps both statements on the same connection. */
    private long insert(String sql, Object... arguments) {
        jdbcTemplate.update(sql, arguments);
        return jdbcTemplate.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }

    private static void assertRejected(int errorCode, String constraintName, ThrowingCallable operation) {
        assertThatThrownBy(operation)
                .cause()
                .isInstanceOfSatisfying(SQLException.class, exception -> {
                    assertThat(exception.getErrorCode()).isEqualTo(errorCode);
                    assertThat(exception.getMessage()).contains(constraintName);
                });
    }
}
