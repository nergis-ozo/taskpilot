package com.taskpilot.service;

import com.taskpilot.domain.Project;
import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.ProjectRequest;
import com.taskpilot.dto.ProjectResponse;
import com.taskpilot.exception.ConflictException;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.mapper.ProjectMapper;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.TaskRepository;
import com.taskpilot.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Project business rules. Every project has an existing owner, who can be
 * reassigned; PUT replaces all fields. A project with tasks cannot be deleted.
 * Projects are read with their owner in the same statement (see
 * {@link ProjectRepository}), so mapping inside the transaction adds no query.
 */
@Service
@Transactional(readOnly = true)
public class ProjectService {

    static final String CONTAINS_TASKS = "Project cannot be deleted because it contains tasks";

    private static final String RESOURCE_NAME = "Project";
    private static final String OWNER_RESOURCE_NAME = "User";

    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;
    private final TaskRepository taskRepository;

    public ProjectService(
            ProjectRepository projectRepository, UserRepository userRepository, TaskRepository taskRepository) {
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
    }

    @Transactional
    public ProjectResponse create(ProjectRequest request) {
        User owner = getOwner(request.ownerId());
        Project project = projectRepository.saveAndFlush(new Project(request.name(), request.description(), owner));
        return ProjectMapper.toResponse(project);
    }

    public PageResponse<ProjectResponse> findAll(Integer page, Integer size) {
        return PageResponse.from(projectRepository.findAll(PageRequests.of(page, size)).map(ProjectMapper::toResponse));
    }

    public ProjectResponse findById(Long id) {
        return ProjectMapper.toResponse(getProject(id));
    }

    /** Every reference is resolved before anything changes, so a rejected request changes nothing. */
    @Transactional
    public ProjectResponse update(Long id, ProjectRequest request) {
        Project project = getProject(id);
        User owner = project.getOwner().getId().equals(request.ownerId())
                ? project.getOwner()
                : getOwner(request.ownerId());
        project.setName(request.name());
        project.setDescription(request.description());
        project.setOwner(owner);
        return ProjectMapper.toResponse(projectRepository.saveAndFlush(project));
    }

    @Transactional
    public void delete(Long id) {
        Project project = getProject(id);
        if (taskRepository.existsByProjectId(id)) {
            throw new ConflictException(CONTAINS_TASKS);
        }
        projectRepository.delete(project);
        projectRepository.flush();
    }

    private Project getProject(Long id) {
        return projectRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException(RESOURCE_NAME, id));
    }

    private User getOwner(Long ownerId) {
        return userRepository.findById(ownerId)
                .orElseThrow(() -> new ResourceNotFoundException(OWNER_RESOURCE_NAME, ownerId));
    }
}
