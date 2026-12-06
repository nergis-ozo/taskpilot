package com.taskpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.UserSummary;
import com.taskpilot.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

/**
 * Statement budgets of the Task service (CP-1 §3, D5), measured with Hibernate
 * statistics on a clean session. The counts include the mapping to DTOs, which
 * runs inside the service. Every task has its own assignee, so any lazy loading
 * per row would show up as extra statements.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, TaskService.class})
class TaskServiceQueryCountTests {

    private static final int ASSIGNED_TASKS = 4;

    @Autowired
    private TaskService taskService;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private Statistics statistics;
    private Project project;
    private final List<Long> taskIds = new ArrayList<>();
    private final List<String> assigneeNames = new ArrayList<>();
    private final List<UserSummary> assignees = new ArrayList<>();

    /** Tasks 0..3 each with a distinct assignee, then one unassigned task, in ascending id order. */
    @BeforeEach
    void setUp() {
        User owner = entityManager.persist(new User("Owner", "owner@example.com"));
        project = entityManager.persist(new Project("Apollo", null, owner));
        for (int i = 0; i < ASSIGNED_TASKS; i++) {
            User assignee = entityManager.persist(new User("Assignee " + i, "assignee" + i + "@example.com"));
            taskIds.add(entityManager.persist(new Task("Task " + i, null, project, assignee)).getId());
            assigneeNames.add(assignee.getName());
            assignees.add(new UserSummary(assignee.getId(), assignee.getName()));
        }
        taskIds.add(entityManager.persist(new Task("Unassigned", null, project, null)).getId());
        entityManager.flush();
        entityManager.clear();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
    }

    /** A full first page with more data behind it: existence check, data query and count query. */
    @Test
    void listWithARequiredCountUsesExactlyThreeStatements() {
        PageResponse<TaskResponse> page = taskService.findByProject(project.getId(), null, null, 0, 3);

        assertThat(page.content()).extracting(TaskResponse::id).containsExactlyElementsOf(taskIds.subList(0, 3));
        assertThat(page.content()).extracting(response -> response.assignee().name())
                .containsExactlyElementsOf(assigneeNames.subList(0, 3));
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
        System.out.println("Task list statements (count required): " + statistics.getPrepareStatementCount());
    }

    /** All rows fit on the page, so Spring Data skips the count: existence check and data query. */
    @Test
    void listWithoutARequiredCountUsesExactlyTwoStatements() {
        PageResponse<TaskResponse> page = taskService.findByProject(project.getId(), null, null, null, null);

        assertThat(page.content()).extracting(TaskResponse::id).containsExactlyElementsOf(taskIds);
        List<UserSummary> expectedAssignees = new ArrayList<>(assignees);
        expectedAssignees.add(null);
        assertThat(page.content()).extracting(TaskResponse::assignee).containsExactlyElementsOf(expectedAssignees);
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        System.out.println("Task list statements (no count): " + statistics.getPrepareStatementCount());
    }

    @Test
    void listOfAnUnknownProjectStopsAfterTheExistenceCheck() {
        assertThatThrownBy(() -> taskService.findByProject(999_999L, null, null, null, null))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }

    @Test
    void readingAnAssignedTaskUsesExactlyOneStatement() {
        TaskResponse response = taskService.findById(taskIds.get(2));

        assertThat(response.project().name()).isEqualTo("Apollo");
        assertThat(response.assignee().name()).isEqualTo(assigneeNames.get(2));
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        System.out.println("Task read statements: " + statistics.getPrepareStatementCount());
    }

    @Test
    void readingAnUnassignedTaskUsesExactlyOneStatement() {
        TaskResponse response = taskService.findById(taskIds.get(ASSIGNED_TASKS));

        assertThat(response.project().name()).isEqualTo("Apollo");
        assertThat(response.assignee()).isNull();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }
}
