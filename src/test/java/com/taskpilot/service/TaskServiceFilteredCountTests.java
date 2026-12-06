package com.taskpilot.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;
import jakarta.persistence.EntityManagerFactory;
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
 * T-F1: the count query with filters. Every request asks for a full first page
 * of a larger result, so Spring Data must run the count query; the expected
 * totals differ from the page content and from the totals that a count query
 * without its status, assignee or project condition would return.
 *
 * <p>Fixture, in ascending id order. Project P: p1 TODO Ana, p2 TODO unassigned,
 * p3 DONE Ana, p4 TODO Ana, p5 IN_PROGRESS Bob, p6 TODO Bob, p7 TODO Ana,
 * p8 DONE unassigned. Project Q: q1 TODO Ana, q2 TODO Ana, q3 DONE Ana.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, TaskService.class})
class TaskServiceFilteredCountTests {

    @Autowired
    private TaskService taskService;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private Statistics statistics;
    private long projectId;
    private long anaId;
    private Task p1;
    private Task p2;
    private Task p3;
    private Task p4;

    @BeforeEach
    void setUp() {
        User owner = entityManager.persist(new User("Owner", "owner@example.com"));
        User ana = entityManager.persist(new User("Ana", "ana@example.com"));
        User bob = entityManager.persist(new User("Bob", "bob@example.com"));
        Project p = entityManager.persist(new Project("P", null, owner));
        Project q = entityManager.persist(new Project("Q", null, owner));
        p1 = persistTask("p1", p, ana, TaskStatus.TODO);
        p2 = persistTask("p2", p, null, TaskStatus.TODO);
        p3 = persistTask("p3", p, ana, TaskStatus.DONE);
        p4 = persistTask("p4", p, ana, TaskStatus.TODO);
        persistTask("p5", p, bob, TaskStatus.IN_PROGRESS);
        persistTask("p6", p, bob, TaskStatus.TODO);
        persistTask("p7", p, ana, TaskStatus.TODO);
        persistTask("p8", p, null, TaskStatus.DONE);
        persistTask("q1", q, ana, TaskStatus.TODO);
        persistTask("q2", q, ana, TaskStatus.TODO);
        persistTask("q3", q, ana, TaskStatus.DONE);
        entityManager.flush();
        entityManager.clear();
        projectId = p.getId();
        anaId = ana.getId();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
    }

    /** TODO in P: p1, p2, p4, p6, p7. Without the status condition: 8; without the project condition: 7. */
    @Test
    void statusFilterCountsOnlyMatchingTasksOfTheProject() {
        PageResponse<TaskResponse> page = taskService.findByProject(projectId, TaskStatusDto.TODO, null, 0, 2);

        assertThat(page.content()).extracting(TaskResponse::id).containsExactly(p1.getId(), p2.getId());
        assertThat(page.content()).extracting(TaskResponse::status).containsOnly(TaskStatusDto.TODO);
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(page.totalPages()).isEqualTo(3);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
    }

    /** Ana in P: p1, p3, p4, p7. Without the assignee condition: 8; without the project condition: 7. */
    @Test
    void assigneeFilterCountsOnlyTheAssigneesTasksOfTheProject() {
        PageResponse<TaskResponse> page = taskService.findByProject(projectId, null, anaId, 0, 2);

        assertThat(page.content()).extracting(TaskResponse::id).containsExactly(p1.getId(), p3.getId());
        assertThat(page.content()).extracting(response -> response.assignee().name()).containsOnly("Ana");
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.totalElements()).isEqualTo(4);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
    }

    /**
     * TODO and Ana in P: p1, p4, p7. Without the status condition: 4; without the
     * assignee condition: 5; without the project condition: 5.
     */
    @Test
    void combinedFiltersCountOnlyTasksMatchingBoth() {
        PageResponse<TaskResponse> page = taskService.findByProject(projectId, TaskStatusDto.TODO, anaId, 0, 2);

        assertThat(page.content()).extracting(TaskResponse::id).containsExactly(p1.getId(), p4.getId());
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(2);
        assertThat(page.totalElements()).isEqualTo(3);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
    }

    /** The content of a filtered page is mapped completely; the statement count above already includes it. */
    @Test
    void filteredPageIsMappedWithProjectAndAssigneeWithoutExtraStatements() {
        PageResponse<TaskResponse> page = taskService.findByProject(projectId, TaskStatusDto.TODO, null, 0, 2);

        assertThat(page.content()).extracting(response -> response.project().name()).containsOnly("P");
        assertThat(page.content()).extracting(response -> response.assignee() == null ? null : response.assignee().name())
                .containsExactly("Ana", null);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
        List<String> titles = page.content().stream().map(TaskResponse::title).toList();
        assertThat(titles).containsExactly("p1", "p2");
    }

    private Task persistTask(String title, Project project, User assignee, TaskStatus status) {
        Task task = new Task(title, null, project, assignee);
        task.setStatus(status);
        return entityManager.persist(task);
    }
}
