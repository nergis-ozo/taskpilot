package com.taskpilot.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Verifies entity behavior that only shows up when writing to MySQL:
 * timestamps and the non-updatable task project.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class EntityPersistenceTests {

    private static final DateTimeFormatter UTC_DATETIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC);

    @Autowired
    private TestEntityManager entityManager;

    @Test
    void timestampsAreSetOnInsertWithMicrosecondPrecision() {
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);

        User user = entityManager.persistFlushFind(new User("User", "user@example.com"));

        assertThat(user.getCreatedAt()).isNotNull().isEqualTo(user.getUpdatedAt()).isAfterOrEqualTo(before);
        assertThat(user.getCreatedAt().getNano() % 1_000).isZero();
    }

    @Test
    void timestampsAreStoredInUtc() {
        User user = entityManager.persistAndFlush(new User("User", "user@example.com"));

        assertThat(storedTimestamps("users", user.getId()))
                .isEqualTo(UTC_DATETIME.format(user.getCreatedAt()) + " " + UTC_DATETIME.format(user.getUpdatedAt()));
    }

    @Test
    void timestampsAreReadBackUnchanged() {
        User user = entityManager.persistAndFlush(new User("User", "user@example.com"));
        entityManager.clear();

        User reloaded = entityManager.find(User.class, user.getId());

        assertThat(reloaded.getCreatedAt()).isEqualTo(user.getCreatedAt());
        assertThat(reloaded.getUpdatedAt()).isEqualTo(user.getUpdatedAt());
    }

    @Test
    void updateRefreshesOnlyUpdatedAt() {
        User user = entityManager.persistAndFlush(new User("User", "user@example.com"));
        Instant createdAt = user.getCreatedAt();
        waitUntilClockPasses(createdAt);

        user.setName("Renamed user");
        entityManager.flush();
        entityManager.clear();

        User reloaded = entityManager.find(User.class, user.getId());
        assertThat(reloaded.getName()).isEqualTo("Renamed user");
        assertThat(reloaded.getCreatedAt()).isEqualTo(createdAt);
        assertThat(reloaded.getUpdatedAt()).isAfter(createdAt);
    }

    @Test
    void projectOfTaskIsNotUpdated() {
        long ownerId = insert("INSERT INTO users (name, email, created_at, updated_at)"
                + " VALUES ('Owner', 'owner@example.com', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))");
        long originalProjectId = insertProject(ownerId);
        long otherProjectId = insertProject(ownerId);
        long taskId = insert("INSERT INTO tasks (title, status, project_id, created_at, updated_at)"
                + " VALUES ('Task', 'TODO', " + originalProjectId + ", UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))");

        Task task = entityManager.find(Task.class, taskId);
        ReflectionTestUtils.setField(task, "project", entityManager.find(Project.class, otherProjectId));
        entityManager.flush();
        entityManager.clear();

        assertThat(entityManager.find(Task.class, taskId).getProject().getId()).isEqualTo(originalProjectId);
    }

    private long insertProject(long ownerId) {
        return insert("INSERT INTO projects (name, owner_id, created_at, updated_at)"
                + " VALUES ('Project', " + ownerId + ", UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))");
    }

    private long insert(String sql) {
        entityManager.getEntityManager().createNativeQuery(sql).executeUpdate();
        return ((Number) entityManager.getEntityManager()
                .createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult()).longValue();
    }

    private String storedTimestamps(String table, Long id) {
        return (String) entityManager.getEntityManager().createNativeQuery(
                        "SELECT CONCAT(DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'), ' ',"
                                + " DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f')) FROM " + table + " WHERE id = ?")
                .setParameter(1, id)
                .getSingleResult();
    }

    private static void waitUntilClockPasses(Instant instant) {
        while (!Instant.now().truncatedTo(ChronoUnit.MICROS).isAfter(instant)) {
            Thread.onSpinWait();
        }
    }
}
