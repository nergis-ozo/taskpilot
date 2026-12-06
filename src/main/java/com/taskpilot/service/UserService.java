package com.taskpilot.service;

import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.UserRequest;
import com.taskpilot.dto.UserResponse;
import com.taskpilot.exception.ConflictException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.mapper.UserMapper;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.TaskRepository;
import com.taskpilot.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User business rules. Emails are unique as defined by the column's collation
 * and stored exactly as submitted. The pre-checks give the usual answer; a
 * concurrent duplicate that passes them fails on the unique constraint at
 * {@code saveAndFlush}, inside this transaction, and the centralized handler
 * returns the same 409.
 */
@Service
@Transactional(readOnly = true)
public class UserService {

    static final String EMAIL_IN_USE = "Email already in use";
    static final String OWNS_PROJECTS = "User cannot be deleted because it owns projects";
    static final String ASSIGNED_TO_TASKS = "User cannot be deleted because it is assigned to tasks";

    private static final String RESOURCE_NAME = "User";

    private final UserRepository userRepository;
    private final ProjectRepository projectRepository;
    private final TaskRepository taskRepository;

    public UserService(
            UserRepository userRepository, ProjectRepository projectRepository, TaskRepository taskRepository) {
        this.userRepository = userRepository;
        this.projectRepository = projectRepository;
        this.taskRepository = taskRepository;
    }

    @Transactional
    public UserResponse create(UserRequest request) {
        if (userRepository.existsByEmail(request.email())) {
            throw new ConflictException(EMAIL_IN_USE);
        }
        User user = userRepository.saveAndFlush(new User(request.name(), request.email()));
        return UserMapper.toResponse(user);
    }

    public PageResponse<UserResponse> findAll(Integer page, Integer size) {
        return PageResponse.from(userRepository.findAll(PageRequests.of(page, size)).map(UserMapper::toResponse));
    }

    public UserResponse findById(Long id) {
        return UserMapper.toResponse(getUser(id));
    }

    /** The email check runs before the entity changes, so no pending change is flushed by the query. */
    @Transactional
    public UserResponse update(Long id, UserRequest request) {
        User user = getUser(id);
        if (userRepository.existsByEmailAndIdNot(request.email(), id)) {
            throw new ConflictException(EMAIL_IN_USE);
        }
        user.setName(request.name());
        user.setEmail(request.email());
        return UserMapper.toResponse(userRepository.saveAndFlush(user));
    }

    @Transactional
    public void delete(Long id) {
        User user = getUser(id);
        if (projectRepository.existsByOwnerId(id)) {
            throw new ConflictException(OWNS_PROJECTS);
        }
        if (taskRepository.existsByAssigneeId(id)) {
            throw new ConflictException(ASSIGNED_TO_TASKS);
        }
        userRepository.delete(user);
        userRepository.flush();
    }

    private User getUser(Long id) {
        return userRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException(RESOURCE_NAME, id));
    }
}
