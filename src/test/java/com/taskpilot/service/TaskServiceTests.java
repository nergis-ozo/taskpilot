package com.taskpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.taskpilot.domain.BaseEntity;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.ProjectSummary;
import com.taskpilot.dto.TaskRequest;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;
import com.taskpilot.dto.UserSummary;
import com.taskpilot.exception.InvalidRequestParameterException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.TaskRepository;
import com.taskpilot.repository.UserRepository;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class TaskServiceTests {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05.123456Z");
    private static final long PROJECT_ID = 3L;
    private static final long TASK_ID = 5L;
    private static final long ANA_ID = 7L;
    private static final long BOB_ID = 8L;
    private static final ProjectSummary APOLLO = new ProjectSummary(PROJECT_ID, "Apollo");

    @Mock
    private TaskRepository taskRepository;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private UserRepository userRepository;

    private TaskService taskService;

    private User ana;
    private User bob;
    private Project apollo;

    @BeforeEach
    void setUp() {
        taskService = new TaskService(taskRepository, projectRepository, userRepository);
        User owner = persisted(new User("Owner", "owner@example.com"), 6L);
        ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        bob = persisted(new User("Bob", "bob@example.com"), BOB_ID);
        apollo = persisted(new Project("Apollo", "Moon", owner), PROJECT_ID);
    }

    @Test
    void createSavesAndFlushesATodoTaskWithItsAssigneeExactlyAsSubmitted() {
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(taskRepository.saveAndFlush(any(Task.class)))
                .thenAnswer(invocation -> persisted(invocation.getArgument(0), TASK_ID));

        TaskResponse response = taskService.create(PROJECT_ID, new TaskRequest(" Launch ", "", ANA_ID));

        ArgumentCaptor<Task> saved = ArgumentCaptor.forClass(Task.class);
        InOrder order = inOrder(projectRepository, userRepository, taskRepository);
        order.verify(projectRepository).findById(PROJECT_ID);
        order.verify(userRepository).findById(ANA_ID);
        order.verify(taskRepository).saveAndFlush(saved.capture());
        verifyNoMoreInteractions(projectRepository, userRepository, taskRepository);
        assertThat(saved.getValue().getTitle()).isEqualTo(" Launch ");
        assertThat(saved.getValue().getDescription()).isEmpty();
        assertThat(saved.getValue().getStatus()).isEqualTo(TaskStatus.TODO);
        assertThat(saved.getValue().getProject()).isSameAs(apollo);
        assertThat(saved.getValue().getAssignee()).isSameAs(ana);
        assertThat(response).isEqualTo(new TaskResponse(TASK_ID, " Launch ", "", TaskStatusDto.TODO, APOLLO,
                new UserSummary(ANA_ID, "Ana"), NOW, NOW));
    }

    @Test
    void createWithoutAssigneeSavesAnUnassignedTodoTaskWithoutLookingUpAUser() {
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(taskRepository.saveAndFlush(any(Task.class)))
                .thenAnswer(invocation -> persisted(invocation.getArgument(0), TASK_ID));

        TaskResponse response = taskService.create(PROJECT_ID, new TaskRequest("Launch", null, null));

        assertThat(response).isEqualTo(
                new TaskResponse(TASK_ID, "Launch", null, TaskStatusDto.TODO, APOLLO, null, NOW, NOW));
        verifyNoInteractions(userRepository);
    }

    @Test
    void createInUnknownProjectThrowsNotFoundBeforeResolvingTheAssignee() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.create(99L, new TaskRequest("Launch", null, 98L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project with id 99 not found");

        verifyNoInteractions(userRepository, taskRepository);
    }

    @Test
    void createWithUnknownAssigneeThrowsNotFoundWithoutSaving() {
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(userRepository.findById(98L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.create(PROJECT_ID, new TaskRequest("Launch", null, 98L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 98 not found");

        verifyNoInteractions(taskRepository);
    }

    @ParameterizedTest
    @EnumSource(TaskStatusDto.class)
    void findByProjectChecksTheProjectThenQueriesWithTheMappedFilters(TaskStatusDto status) {
        Task task = persisted(new Task("Launch", null, apollo, ana), TASK_ID);
        task.setStatus(TaskStatus.valueOf(status.name()));
        Pageable expected = PageRequest.of(1, 100, Sort.by(Sort.Direction.ASC, "id"));
        when(projectRepository.existsById(PROJECT_ID)).thenReturn(true);
        when(taskRepository.findByProjectFiltered(PROJECT_ID, TaskStatus.valueOf(status.name()), ANA_ID, expected))
                .thenReturn(new PageImpl<>(List.of(task), expected, 101));

        PageResponse<TaskResponse> page = taskService.findByProject(PROJECT_ID, status, ANA_ID, 1, 1000);

        assertThat(page).isEqualTo(new PageResponse<>(List.of(new TaskResponse(TASK_ID, "Launch", null, status,
                APOLLO, new UserSummary(ANA_ID, "Ana"), NOW, NOW)), 1, 100, 101, 2));
        InOrder order = inOrder(projectRepository, taskRepository);
        order.verify(projectRepository).existsById(PROJECT_ID);
        order.verify(taskRepository).findByProjectFiltered(PROJECT_ID, TaskStatus.valueOf(status.name()), ANA_ID,
                expected);
        verifyNoMoreInteractions(projectRepository, taskRepository);
        verifyNoInteractions(userRepository);
    }

    @Test
    void findByProjectWithoutFiltersPassesNullsAndTheDefaultPage() {
        Task unassigned = persisted(new Task("Unassigned", null, apollo, null), TASK_ID);
        Pageable expected = PageRequest.of(0, 20, Sort.by(Sort.Direction.ASC, "id"));
        when(projectRepository.existsById(PROJECT_ID)).thenReturn(true);
        when(taskRepository.findByProjectFiltered(PROJECT_ID, null, null, expected))
                .thenReturn(new PageImpl<>(List.of(unassigned), expected, 1));

        PageResponse<TaskResponse> page = taskService.findByProject(PROJECT_ID, null, null, null, null);

        assertThat(page).isEqualTo(new PageResponse<>(List.of(new TaskResponse(TASK_ID, "Unassigned", null,
                TaskStatusDto.TODO, APOLLO, null, NOW, NOW)), 0, 20, 1, 1));
        verify(taskRepository).findByProjectFiltered(PROJECT_ID, null, null, expected);
    }

    @Test
    void findByProjectOfUnknownProjectThrowsNotFoundWithoutQueryingTasks() {
        when(projectRepository.existsById(99L)).thenReturn(false);

        assertThatThrownBy(() -> taskService.findByProject(99L, null, null, null, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project with id 99 not found");

        verifyNoInteractions(taskRepository, userRepository);
    }

    @Test
    void findByProjectRejectsAnUnsupportedOffsetWithoutQuerying() {
        assertThatThrownBy(() -> taskService.findByProject(PROJECT_ID, null, null, Integer.MAX_VALUE, 100))
                .isInstanceOf(InvalidRequestParameterException.class)
                .extracting(e -> ((InvalidRequestParameterException) e).getParameterName())
                .isEqualTo("page");

        verifyNoInteractions(projectRepository, taskRepository, userRepository);
    }

    @Test
    void findByIdReturnsTheTaskWithItsSummaries() {
        Task task = persisted(new Task("Launch", "Countdown", apollo, ana), TASK_ID);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));

        TaskResponse response = taskService.findById(TASK_ID);

        assertThat(response).isEqualTo(new TaskResponse(TASK_ID, "Launch", "Countdown", TaskStatusDto.TODO, APOLLO,
                new UserSummary(ANA_ID, "Ana"), NOW, NOW));
        verifyNoMoreInteractions(taskRepository);
        verifyNoInteractions(projectRepository, userRepository);
    }

    @Test
    void findByIdOfUnknownTaskThrowsNotFound() {
        when(taskRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.findById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Task with id 99 not found");
    }

    @Test
    void updateReplacesAllFieldsAndReassignsTheTask() {
        Task task = persisted(new Task("Launch", "Countdown", apollo, ana), TASK_ID);
        task.setStatus(TaskStatus.IN_PROGRESS);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(userRepository.findById(BOB_ID)).thenReturn(Optional.of(bob));
        when(taskRepository.saveAndFlush(task)).thenReturn(task);

        TaskResponse response = taskService.update(TASK_ID, new TaskRequest("Landing", "Eagle", BOB_ID));

        assertThat(task.getTitle()).isEqualTo("Landing");
        assertThat(task.getDescription()).isEqualTo("Eagle");
        assertThat(task.getAssignee()).isSameAs(bob);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(task.getProject()).isSameAs(apollo);
        assertThat(response).isEqualTo(new TaskResponse(TASK_ID, "Landing", "Eagle", TaskStatusDto.IN_PROGRESS,
                APOLLO, new UserSummary(BOB_ID, "Bob"), NOW, NOW));
        InOrder order = inOrder(taskRepository, userRepository);
        order.verify(taskRepository).findById(TASK_ID);
        order.verify(userRepository).findById(BOB_ID);
        order.verify(taskRepository).saveAndFlush(task);
        verifyNoMoreInteractions(taskRepository, userRepository);
        verifyNoInteractions(projectRepository);
    }

    /** D3: PUT is a full replacement; a null assignee unassigns and a null description clears. */
    @Test
    void updateWithoutAssigneeAndDescriptionUnassignsAndClears() {
        Task task = persisted(new Task("Launch", "Countdown", apollo, ana), TASK_ID);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(taskRepository.saveAndFlush(task)).thenReturn(task);

        TaskResponse response = taskService.update(TASK_ID, new TaskRequest("Launch", null, null));

        assertThat(task.getAssignee()).isNull();
        assertThat(task.getDescription()).isNull();
        assertThat(response.assignee()).isNull();
        assertThat(response.description()).isNull();
        verify(taskRepository).saveAndFlush(task);
        verifyNoInteractions(userRepository);
    }

    @Test
    void updateKeepingTheAssigneeDoesNotLoadTheUserAgain() {
        Task task = persisted(new Task("Launch", null, apollo, ana), TASK_ID);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(taskRepository.saveAndFlush(task)).thenReturn(task);

        TaskResponse response = taskService.update(TASK_ID, new TaskRequest("Launch", null, ANA_ID));

        assertThat(task.getAssignee()).isSameAs(ana);
        assertThat(response.assignee()).isEqualTo(new UserSummary(ANA_ID, "Ana"));
        verifyNoInteractions(userRepository);
    }

    @Test
    void updateOfAnUnassignedTaskLoadsTheNewAssignee() {
        Task task = persisted(new Task("Launch", null, apollo, null), TASK_ID);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(taskRepository.saveAndFlush(task)).thenReturn(task);

        TaskResponse response = taskService.update(TASK_ID, new TaskRequest("Launch", null, ANA_ID));

        assertThat(task.getAssignee()).isSameAs(ana);
        assertThat(response.assignee()).isEqualTo(new UserSummary(ANA_ID, "Ana"));
    }

    @Test
    void updateOfUnknownTaskThrowsNotFoundBeforeResolvingTheAssignee() {
        when(taskRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.update(99L, new TaskRequest("Launch", null, 98L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Task with id 99 not found");

        verifyNoInteractions(userRepository, projectRepository);
        verify(taskRepository, never()).saveAndFlush(any());
    }

    @Test
    void updateWithUnknownAssigneeThrowsNotFoundAndKeepsTheTask() {
        Task task = persisted(new Task("Launch", "Countdown", apollo, ana), TASK_ID);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        when(userRepository.findById(98L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.update(TASK_ID, new TaskRequest("Renamed", "Changed", 98L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 98 not found");

        assertThat(task.getTitle()).isEqualTo("Launch");
        assertThat(task.getDescription()).isEqualTo("Countdown");
        assertThat(task.getAssignee()).isSameAs(ana);
        verify(taskRepository, never()).saveAndFlush(any());
        verify(taskRepository, never()).flush();
    }

    static Stream<Arguments> allTransitions() {
        return Arrays.stream(TaskStatus.values()).flatMap(from -> Arrays.stream(TaskStatusDto.values())
                .map(to -> Arguments.of(from, to)));
    }

    /** BR-6: every transition is allowed. D8: the same status writes nothing. */
    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("allTransitions")
    void updateStatusAllowsEveryTransition(TaskStatus from, TaskStatusDto to) {
        Task task = persisted(new Task("Launch", null, apollo, null), TASK_ID);
        task.setStatus(from);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));
        boolean changes = !from.name().equals(to.name());
        if (changes) {
            when(taskRepository.saveAndFlush(task)).thenReturn(task);
        }

        TaskResponse response = taskService.updateStatus(TASK_ID, to);

        assertThat(task.getStatus().name()).isEqualTo(to.name());
        assertThat(response.status()).isEqualTo(to);
        verify(taskRepository).findById(TASK_ID);
        if (changes) {
            verify(taskRepository).saveAndFlush(task);
        }
        verifyNoMoreInteractions(taskRepository);
        verifyNoInteractions(projectRepository, userRepository);
    }

    @Test
    void updateStatusOfUnknownTaskThrowsNotFound() {
        when(taskRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.updateStatus(99L, TaskStatusDto.DONE))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Task with id 99 not found");

        verifyNoMoreInteractions(taskRepository);
    }

    @Test
    void deleteRemovesTheTaskAndFlushes() {
        Task task = persisted(new Task("Launch", null, apollo, ana), TASK_ID);
        when(taskRepository.findById(TASK_ID)).thenReturn(Optional.of(task));

        taskService.delete(TASK_ID);

        InOrder order = inOrder(taskRepository);
        order.verify(taskRepository).findById(TASK_ID);
        order.verify(taskRepository).delete(task);
        order.verify(taskRepository).flush();
        verifyNoMoreInteractions(taskRepository);
        verifyNoInteractions(projectRepository, userRepository);
    }

    @Test
    void deleteOfUnknownTaskThrowsNotFoundWithoutDeleting() {
        when(taskRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.delete(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Task with id 99 not found");

        verifyNoMoreInteractions(taskRepository);
    }

    /** Simulates what JPA sets on insert: the generated id and the timestamps. */
    private static <T extends BaseEntity> T persisted(T entity, long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        ReflectionTestUtils.setField(entity, "createdAt", NOW);
        ReflectionTestUtils.setField(entity, "updatedAt", NOW);
        return entity;
    }
}
