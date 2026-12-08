package com.taskpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.UserRequest;
import com.taskpilot.dto.UserResponse;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class UserServiceTests {

    private static final long ANA_ID = 7L;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private TaskRepository taskRepository;

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, projectRepository, taskRepository);
    }

    @Test
    void createSavesAndFlushesTheUserExactlyAsSubmitted() {
        UserRequest request = new UserRequest(" Ana ", "Ana@Example.COM");
        when(userRepository.existsByEmail("Ana@Example.COM")).thenReturn(false);
        when(userRepository.saveAndFlush(any(User.class)))
                .thenAnswer(invocation -> persisted(invocation.getArgument(0), ANA_ID));

        UserResponse response = userService.create(request);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getName()).isEqualTo(" Ana ");
        assertThat(saved.getValue().getEmail()).isEqualTo("Ana@Example.COM");
        assertThat(response.id()).isEqualTo(ANA_ID);
        assertThat(response.name()).isEqualTo(" Ana ");
        assertThat(response.email()).isEqualTo("Ana@Example.COM");
        assertThat(response.createdAt()).isNotNull();
        assertThat(response.updatedAt()).isEqualTo(response.createdAt());
        verify(userRepository, never()).save(any());
    }

    @Test
    void createWithEmailInUseThrowsConflictWithoutSaving() {
        when(userRepository.existsByEmail("ANA@example.com")).thenReturn(true);

        assertThatThrownBy(() -> userService.create(new UserRequest("Other", "ANA@example.com")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Email already in use");

        verify(userRepository, never()).saveAndFlush(any());
        verify(userRepository, never()).save(any());
    }

    /** E9: a concurrent request passed the pre-check; the database constraint decides. */
    @Test
    void createPropagatesTheDatabaseConstraintViolationOfARace() {
        DataIntegrityViolationException race = new DataIntegrityViolationException("duplicate");
        when(userRepository.existsByEmail("ana@example.com")).thenReturn(false);
        when(userRepository.saveAndFlush(any(User.class))).thenThrow(race);

        assertThatThrownBy(() -> userService.create(new UserRequest("Ana", "ana@example.com"))).isSameAs(race);
    }

    @Test
    void findByIdReturnsTheUser() {
        User ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));

        UserResponse response = userService.findById(ANA_ID);

        assertThat(response).isEqualTo(new UserResponse(
                ANA_ID, "Ana", "ana@example.com", ana.getCreatedAt(), ana.getUpdatedAt()));
    }

    @Test
    void findByIdOfUnknownUserThrowsNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.findById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 99 not found");
    }

    @Test
    void findAllNormalizesThePageRequestAndMapsTheContent() {
        User ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        when(userRepository.findAll(any(Pageable.class)))
                .thenAnswer(invocation -> new PageImpl<>(List.of(ana), invocation.getArgument(0), 101));

        PageResponse<UserResponse> response = userService.findAll(-1, 1000);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(userRepository).findAll(pageable.capture());
        assertThat(pageable.getValue()).isEqualTo(PageRequest.of(0, 100, Sort.by(Sort.Direction.ASC, "id")));
        assertThat(response.content()).extracting(UserResponse::id).containsExactly(ANA_ID);
        assertThat(response.page()).isZero();
        assertThat(response.size()).isEqualTo(100);
        assertThat(response.totalElements()).isEqualTo(101);
        assertThat(response.totalPages()).isEqualTo(2);
    }

    @Test
    void updateReplacesNameAndEmailAndFlushes() {
        User ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(userRepository.existsByEmailAndIdNot("ana.new@example.com", ANA_ID)).thenReturn(false);
        when(userRepository.saveAndFlush(ana)).thenReturn(ana);

        UserResponse response = userService.update(ANA_ID, new UserRequest("Ana Maria", "ana.new@example.com"));

        assertThat(ana.getName()).isEqualTo("Ana Maria");
        assertThat(ana.getEmail()).isEqualTo("ana.new@example.com");
        assertThat(response.name()).isEqualTo("Ana Maria");
        assertThat(response.email()).isEqualTo("ana.new@example.com");
        verify(userRepository).saveAndFlush(ana);
    }

    /** E6: the user's own email in another case is not a conflict. */
    @Test
    void updateAcceptsTheUsersOwnEmailInAnotherCase() {
        User ana = persisted(new User("Ana", "ana@x.com"), ANA_ID);
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(userRepository.existsByEmailAndIdNot("Ana@X.com", ANA_ID)).thenReturn(false);
        when(userRepository.saveAndFlush(ana)).thenReturn(ana);

        UserResponse response = userService.update(ANA_ID, new UserRequest("Ana", "Ana@X.com"));

        assertThat(response.email()).isEqualTo("Ana@X.com");
    }

    /** E9 for update: a concurrent change passed the pre-check; the database constraint decides. */
    @Test
    void updatePropagatesTheDatabaseConstraintViolationOfARace() {
        User bob = persisted(new User("Bob", "bob@example.com"), 8L);
        DataIntegrityViolationException race = new DataIntegrityViolationException("duplicate");
        when(userRepository.findById(8L)).thenReturn(Optional.of(bob));
        when(userRepository.existsByEmailAndIdNot("ana@example.com", 8L)).thenReturn(false);
        when(userRepository.saveAndFlush(bob)).thenThrow(race);

        assertThatThrownBy(() -> userService.update(8L, new UserRequest("Bob", "ana@example.com"))).isSameAs(race);
    }

    @Test
    void findAllRejectsAnUnsupportedOffsetWithoutQuerying() {
        assertThatThrownBy(() -> userService.findAll(Integer.MAX_VALUE, 100))
                .isInstanceOf(InvalidRequestParameterException.class)
                .extracting(e -> ((InvalidRequestParameterException) e).getParameterName())
                .isEqualTo("page");

        verify(userRepository, never()).findAll(any(Pageable.class));
    }

    @Test
    void updateOfUnknownUserThrowsNotFoundBeforeCheckingTheEmail() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.update(99L, new UserRequest("Ana", "ana@example.com")))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 99 not found");

        verify(userRepository, never()).existsByEmailAndIdNot(any(), any());
        verify(userRepository, never()).saveAndFlush(any());
    }

    /** E5: another user's email is a conflict and the user stays unchanged. */
    @Test
    void updateWithAnotherUsersEmailThrowsConflictAndKeepsTheUser() {
        User bob = persisted(new User("Bob", "bob@example.com"), 8L);
        when(userRepository.findById(8L)).thenReturn(Optional.of(bob));
        when(userRepository.existsByEmailAndIdNot("ANA@example.com", 8L)).thenReturn(true);

        assertThatThrownBy(() -> userService.update(8L, new UserRequest("Bobby", "ANA@example.com")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Email already in use");

        assertThat(bob.getName()).isEqualTo("Bob");
        assertThat(bob.getEmail()).isEqualTo("bob@example.com");
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void deleteRemovesTheUserAndFlushes() {
        User ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(projectRepository.existsByOwnerId(ANA_ID)).thenReturn(false);
        when(taskRepository.existsByAssigneeId(ANA_ID)).thenReturn(false);

        userService.delete(ANA_ID);

        InOrder order = inOrder(userRepository);
        order.verify(userRepository).delete(ana);
        order.verify(userRepository).flush();
    }

    @Test
    void deleteOfUnknownUserThrowsNotFound() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> userService.delete(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("User with id 99 not found");

        verify(userRepository, never()).delete(any());
    }

    @Test
    void deleteOfProjectOwnerThrowsConflictWithoutDeleting() {
        User ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(projectRepository.existsByOwnerId(ANA_ID)).thenReturn(true);

        assertThatThrownBy(() -> userService.delete(ANA_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("User cannot be deleted because it owns projects");

        verify(userRepository, never()).delete(any());
        verify(userRepository, never()).flush();
    }

    @Test
    void deleteOfTaskAssigneeThrowsConflictWithoutDeleting() {
        User ana = persisted(new User("Ana", "ana@example.com"), ANA_ID);
        when(userRepository.findById(ANA_ID)).thenReturn(Optional.of(ana));
        when(projectRepository.existsByOwnerId(ANA_ID)).thenReturn(false);
        when(taskRepository.existsByAssigneeId(ANA_ID)).thenReturn(true);

        assertThatThrownBy(() -> userService.delete(ANA_ID))
                .isInstanceOf(ConflictException.class)
                .hasMessage("User cannot be deleted because it is assigned to tasks");

        verify(userRepository, never()).delete(any());
        verify(userRepository, never()).flush();
    }

    /** Simulates what JPA sets on insert: the generated id and the timestamps. */
    private static User persisted(User user, long id) {
        Instant now = Instant.parse("2026-01-02T03:04:05.123456Z");
        ReflectionTestUtils.setField(user, "id", id);
        ReflectionTestUtils.setField(user, "createdAt", now);
        ReflectionTestUtils.setField(user, "updatedAt", now);
        return user;
    }
}
