package com.taskpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.taskpilot.domain.BaseEntity;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.ProjectRequest;
import com.taskpilot.dto.ProjectResponse;
import com.taskpilot.dto.UserSummary;
import com.taskpilot.exception.ConflictException;
import com.taskpilot.exception.InvalidRequestParameterException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.TaskRepository;
import com.taskpilot.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
class ProjectServiceTests {

    private static final Instant NOW = Instant.parse("2026-01-02T03:04:05.123456Z");
    private static final long PROJECT_ID = 3L;
    private static final long ANA_ID = 7L;
    private static final long BOB_ID = 8L;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private TaskRepository taskRepository;

    private ProjectService projectService;

    private User ana;
    private User bob;

    @BeforeEach
    void setUp() {
        projectService = new ProjectService(projectRepository, userRepository, taskRepository);
        ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        bob = persisted(new User("Bob", "bob@example.com"), BOB_ID);
    }

    @Test
    void createSavesAndFlushesTheProjectWithItsOwnerExactlyAsSubmitted() {
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(projectRepository.saveAndFlush(any(Project.class)))
                .thenAnswer(invocation -> persisted(invocation.getArgument(0), PROJECT_ID));

        ProjectResponse response = projectService.create(new ProjectRequest(" Apollo ", "", ANA_ID));

        ArgumentCaptor<Project> saved = ArgumentCaptor.forClass(Project.class);
        verify(projectRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo(" Apollo ");
        assertThat(saved.getValue().getDescription()).isEmpty();
        assertThat(saved.getValue().getOwner()).isSameAs(ana);
        assertThat(response).isEqualTo(new ProjectResponse(
                PROJECT_ID, " Apollo ", "", new UserSummary(ANA_ID, "Ana"), NOW, NOW));
        verify(projectRepository, never()).save(any());
    }

    @Test
    void createWithUnknownOwnerThrowsNotFoundWithoutSaving() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.create(new ProjectRequest("Apollo", null, 99L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 99 not found");

        verifyNoInteractions(projectRepository, taskRepository);
    }

    @Test
    void findByIdReturnsTheProjectWithItsOwnerSummary() {
        Project apollo = persisted(new Project("Apollo", "Moon", ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));

        ProjectResponse response = projectService.findById(PROJECT_ID);

        assertThat(response).isEqualTo(new ProjectResponse(
                PROJECT_ID, "Apollo", "Moon", new UserSummary(ANA_ID, "Ana"), NOW, NOW));
    }

    @Test
    void findByIdOfUnknownProjectThrowsNotFound() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.findById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project with id 99 not found");
    }

    @Test
    void findAllUsesTheSharedPagingRulesAndMapsEveryProject() {
        Project apollo = persisted(new Project("Apollo", null, ana), 3L);
        Project gemini = persisted(new Project("Gemini", "Orbit", bob), 4L);
        Pageable expected = PageRequest.of(1, 100, Sort.by(Sort.Direction.ASC, "id"));
        when(projectRepository.findAll(expected)).thenReturn(new PageImpl<>(List.of(apollo, gemini), expected, 102));

        PageResponse<ProjectResponse> page = projectService.findAll(1, 1000);

        assertThat(page.content()).containsExactly(
                new ProjectResponse(3L, "Apollo", null, new UserSummary(ANA_ID, "Ana"), NOW, NOW),
                new ProjectResponse(4L, "Gemini", "Orbit", new UserSummary(BOB_ID, "Bob"), NOW, NOW));
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(100);
        assertThat(page.totalElements()).isEqualTo(102);
        assertThat(page.totalPages()).isEqualTo(2);
    }

    @Test
    void findAllRejectsAnUnsupportedOffsetWithoutQuerying() {
        assertThatThrownBy(() -> projectService.findAll(Integer.MAX_VALUE, 100))
                .isInstanceOf(InvalidRequestParameterException.class)
                .extracting(e -> ((InvalidRequestParameterException) e).getParameterName())
                .isEqualTo("page");

        verify(projectRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void updateReplacesAllFieldsAndReassignsTheOwner() {
        Project apollo = persisted(new Project("Apollo", "Moon", ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(userRepository.findById(BOB_ID)).thenReturn(Optional.of(bob));
        when(projectRepository.saveAndFlush(apollo)).thenReturn(apollo);

        ProjectResponse response = projectService.update(PROJECT_ID, new ProjectRequest("Apollo 11", "Landing", BOB_ID));

        assertThat(apollo.getName()).isEqualTo("Apollo 11");
        assertThat(apollo.getDescription()).isEqualTo("Landing");
        assertThat(apollo.getOwner()).isSameAs(bob);
        assertThat(response.owner()).isEqualTo(new UserSummary(BOB_ID, "Bob"));
        InOrder order = inOrder(projectRepository, userRepository);
        order.verify(projectRepository).findById(PROJECT_ID);
        order.verify(userRepository).findById(BOB_ID);
        order.verify(projectRepository).saveAndFlush(apollo);
    }

    /** D2: PUT is a full replacement, so a missing description clears the stored one. */
    @Test
    void updateWithoutDescriptionClearsIt() {
        Project apollo = persisted(new Project("Apollo", "Moon", ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(projectRepository.saveAndFlush(apollo)).thenReturn(apollo);

        ProjectResponse response = projectService.update(PROJECT_ID, new ProjectRequest("Apollo", null, ANA_ID));

        assertThat(apollo.getDescription()).isNull();
        assertThat(response.description()).isNull();
    }

    @Test
    void updateKeepingTheOwnerDoesNotLoadTheOwnerAgain() {
        Project apollo = persisted(new Project("Apollo", "Moon", ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(projectRepository.saveAndFlush(apollo)).thenReturn(apollo);

        ProjectResponse response = projectService.update(PROJECT_ID, new ProjectRequest("Apollo", "Moon", ANA_ID));

        assertThat(apollo.getOwner()).isSameAs(ana);
        assertThat(response.owner()).isEqualTo(new UserSummary(ANA_ID, "Ana"));
        verifyNoInteractions(userRepository);
    }

    @Test
    void updateOfUnknownProjectThrowsNotFoundBeforeResolvingTheOwner() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.update(99L, new ProjectRequest("Apollo", null, 98L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project with id 99 not found");

        verifyNoInteractions(userRepository);
        verify(projectRepository, never()).saveAndFlush(any());
    }

    @Test
    void updateWithUnknownOwnerThrowsNotFoundAndKeepsTheProject() {
        Project apollo = persisted(new Project("Apollo", "Moon", ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.update(PROJECT_ID, new ProjectRequest("Renamed", "Changed", 99L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 99 not found");

        assertThat(apollo.getName()).isEqualTo("Apollo");
        assertThat(apollo.getDescription()).isEqualTo("Moon");
        assertThat(apollo.getOwner()).isSameAs(ana);
        verify(projectRepository, never()).saveAndFlush(any());
    }

    @Test
    void deleteRemovesTheProjectAndFlushes() {
        Project apollo = persisted(new Project("Apollo", null, ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(taskRepository.existsByProjectId(PROJECT_ID)).thenReturn(false);

        projectService.delete(PROJECT_ID);

        InOrder order = inOrder(taskRepository, projectRepository);
        order.verify(taskRepository).existsByProjectId(PROJECT_ID);
        order.verify(projectRepository).delete(apollo);
        order.verify(projectRepository).flush();
    }

    @Test
    void deleteOfUnknownProjectThrowsNotFound() {
        when(projectRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> projectService.delete(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Project with id 99 not found");

        verify(taskRepository, never()).existsByProjectId(anyLong());
        verify(projectRepository, never()).delete(any());
        verify(projectRepository, never()).flush();
    }

    @Test
    void deleteOfProjectWithTasksThrowsConflictWithoutDeleting() {
        Project apollo = persisted(new Project("Apollo", null, ana), PROJECT_ID);
        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(apollo));
        when(taskRepository.existsByProjectId(PROJECT_ID)).thenReturn(true);

        assertThatThrownBy(() -> projectService.delete(PROJECT_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Project cannot be deleted because it contains tasks");

        verify(projectRepository, never()).delete(any());
        verify(projectRepository, never()).flush();
    }

    /** Simulates what JPA sets on insert: the generated id and the timestamps. */
    private static <T extends BaseEntity> T persisted(T entity, long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        ReflectionTestUtils.setField(entity, "createdAt", NOW);
        ReflectionTestUtils.setField(entity, "updatedAt", NOW);
        return entity;
    }
}
