package com.taskpilot.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import com.taskpilot.domain.User;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.mapper.TaskMapper;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Optional;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Fixture from plan v3 section 9.2. P1: T-a TODO assigned to U1, T-b TODO
 * unassigned, T-c DONE assigned to U2, T-d IN_PROGRESS unassigned.
 * P2: T-e TODO assigned to U1.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class TaskRepositoryTests {

    private static final Pageable FIRST_PAGE = PageRequest.of(0, 20, Sort.by("id"));

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private Statistics statistics;
    private User u1;
    private User u2;
    private User unrelatedUser;
    private Project p1;
    private Project emptyProject;
    private Task taskA;
    private Task taskB;
    private Task taskC;
    private Task taskD;

    @BeforeEach
    void setUp() {
        u1 = entityManager.persist(new User("User 1", "u1@example.com"));
        u2 = entityManager.persist(new User("User 2", "u2@example.com"));
        unrelatedUser = entityManager.persist(new User("Unrelated", "unrelated@example.com"));
        p1 = entityManager.persist(new Project("Project 1", null, u1));
        Project p2 = entityManager.persist(new Project("Project 2", null, u2));
        emptyProject = entityManager.persist(new Project("Empty project", null, u1));
        taskA = persistTask("T-a", p1, u1, TaskStatus.TODO);
        taskB = persistTask("T-b", p1, null, TaskStatus.TODO);
        taskC = persistTask("T-c", p1, u2, TaskStatus.DONE);
        taskD = persistTask("T-d", p1, null, TaskStatus.IN_PROGRESS);
        persistTask("T-e", p2, u1, TaskStatus.TODO);
        entityManager.flush();
        entityManager.clear();

        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
    }

    @Test
    void f1WithoutFiltersReturnsAllProjectTasksIncludingUnassigned() {
        Page<Task> page = filter(null, null, FIRST_PAGE);

        assertThat(titles(page)).containsExactly("T-a", "T-b", "T-c", "T-d");
        assertThat(page.getTotalElements()).isEqualTo(4);
    }

    @Test
    void f2StatusFilterIncludesUnassignedTasks() {
        assertThat(titles(filter(TaskStatus.TODO, null, FIRST_PAGE))).containsExactly("T-a", "T-b");
    }

    @Test
    void f3StatusFilterCanMatchOnlyUnassignedTasks() {
        assertThat(titles(filter(TaskStatus.IN_PROGRESS, null, FIRST_PAGE))).containsExactly("T-d");
    }

    @Test
    void f4AssigneeFilterIsLimitedToTheProject() {
        assertThat(titles(filter(null, u1.getId(), FIRST_PAGE))).containsExactly("T-a");
    }

    @Test
    void f5StatusAndAssigneeFiltersAreCombined() {
        assertThat(titles(filter(TaskStatus.TODO, u1.getId(), FIRST_PAGE))).containsExactly("T-a");
    }

    @Test
    void f6CombinedFiltersWithoutMatchReturnEmptyPage() {
        assertThat(filter(TaskStatus.DONE, u1.getId(), FIRST_PAGE)).isEmpty();
    }

    @Test
    void f7UnknownAssigneeReturnsEmptyPage() {
        Page<Task> page = filter(null, 999_999L, FIRST_PAGE);

        assertThat(page).isEmpty();
        assertThat(page.getTotalElements()).isZero();
    }

    @Test
    void f8CountIncludesUnassignedTasks() {
        Page<Task> page = filter(null, null, PageRequest.of(0, 2, Sort.by("id")));

        assertThat(titles(page)).containsExactly("T-a", "T-b");
        assertThat(page.getTotalElements()).isEqualTo(4);
    }

    @Test
    void f9PageLoadsRelationshipsWithoutExtraStatements() {
        Page<Task> page = filter(null, null, FIRST_PAGE);
        long queryStatements = statistics.getPrepareStatementCount();

        touchRelationships(page.getContent());

        assertThat(queryStatements).isLessThanOrEqualTo(2);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(queryStatements);
        System.out.println("F9 statements: " + queryStatements);
    }

    @Test
    void f9bPageWithRequiredCountUsesExactlyTwoStatements() {
        Page<Task> page = filter(null, null, PageRequest.of(0, 2, Sort.by("id")));

        touchRelationships(page.getContent());

        assertThat(page.getTotalElements()).isEqualTo(4);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        System.out.println("F9b statements: " + statistics.getPrepareStatementCount());
    }

    @Test
    void pagesAreOrderedByAscendingId() {
        List<Task> first = filter(null, null, PageRequest.of(0, 2, Sort.by("id"))).getContent();
        List<Task> second = filter(null, null, PageRequest.of(1, 2, Sort.by("id"))).getContent();

        assertThat(first).extracting(Task::getId).containsExactly(taskA.getId(), taskB.getId());
        assertThat(second).extracting(Task::getId).containsExactly(taskC.getId(), taskD.getId());
    }

    @Test
    void f10FindByIdLoadsUnassignedTaskWithProjectInOneStatement() {
        Optional<Task> task = taskRepository.findById(taskB.getId());

        assertThat(task).isPresent();
        assertThat(task.get().getAssignee()).isNull();
        assertThat(task.get().getProject().getName()).isEqualTo("Project 1");
        assertThat(Hibernate.isInitialized(task.get().getProject())).isTrue();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
        System.out.println("F10 statements: " + statistics.getPrepareStatementCount());
    }

    @Test
    void findByIdLoadsAssignedTaskWithProjectAndAssigneeInOneStatement() {
        Task task = taskRepository.findById(taskA.getId()).orElseThrow();

        touchRelationships(List.of(task));

        assertThat(task.getAssignee().getName()).isEqualTo("User 1");
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }

    @Test
    void mappingAFilteredPageToResponsesAddsNoStatement() {
        Page<Task> page = filter(null, null, PageRequest.of(0, 3, Sort.by("id")));
        long queryStatements = statistics.getPrepareStatementCount();

        List<TaskResponse> responses = page.getContent().stream().map(TaskMapper::toResponse).toList();

        assertThat(responses).extracting(TaskResponse::title).containsExactly("T-a", "T-b", "T-c");
        assertThat(responses).extracting(response -> response.assignee() == null ? null : response.assignee().name())
                .containsExactly("User 1", null, "User 2");
        assertThat(responses).extracting(response -> response.project().name()).containsOnly("Project 1");
        assertThat(queryStatements).isEqualTo(2);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(queryStatements);
    }

    @Test
    void mappingATaskFoundByIdAddsNoStatement() {
        Task task = taskRepository.findById(taskC.getId()).orElseThrow();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);

        TaskResponse response = TaskMapper.toResponse(task);

        assertThat(response.project().name()).isEqualTo("Project 1");
        assertThat(response.assignee().name()).isEqualTo("User 2");
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }

    @Test
    void existsByProjectIdIsTrueForProjectWithTasks() {
        assertThat(taskRepository.existsByProjectId(p1.getId())).isTrue();
    }

    @Test
    void existsByProjectIdIsFalseForProjectWithoutTasks() {
        assertThat(taskRepository.existsByProjectId(emptyProject.getId())).isFalse();
    }

    @Test
    void existsByAssigneeIdIsTrueForAssignedUser() {
        assertThat(taskRepository.existsByAssigneeId(u2.getId())).isTrue();
    }

    @Test
    void existsByAssigneeIdIsFalseForUserWithoutTasks() {
        assertThat(taskRepository.existsByAssigneeId(unrelatedUser.getId())).isFalse();
    }

    @Test
    void savedTaskIsStoredWithTodoStatus() {
        Task saved = taskRepository.saveAndFlush(
                new Task("New task", null, entityManager.find(Project.class, p1.getId()), null));
        entityManager.clear();

        assertThat(entityManager.find(Task.class, saved.getId()).getStatus()).isEqualTo(TaskStatus.TODO);
    }

    private Page<Task> filter(TaskStatus status, Long assigneeId, Pageable pageable) {
        return taskRepository.findByProjectFiltered(p1.getId(), status, assigneeId, pageable);
    }

    private Task persistTask(String title, Project project, User assignee, TaskStatus status) {
        Task task = new Task(title, null, project, assignee);
        task.setStatus(status);
        return entityManager.persist(task);
    }

    /** Reads non-ID fields, so that any lazy loading would run a statement. */
    private static void touchRelationships(List<Task> tasks) {
        for (Task task : tasks) {
            assertThat(task.getProject().getName()).isNotBlank();
            assertThat(Hibernate.isInitialized(task.getProject())).isTrue();
            if (task.getAssignee() != null) {
                assertThat(task.getAssignee().getName()).isNotBlank();
                assertThat(Hibernate.isInitialized(task.getAssignee())).isTrue();
            }
        }
    }

    private static List<String> titles(Page<Task> page) {
        return page.getContent().stream().map(Task::getTitle).toList();
    }
}
