package com.taskpilot.service;

import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import com.taskpilot.domain.User;
import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.TaskRequest;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;
import com.taskpilot.exception.ResourceNotFoundException;
import com.taskpilot.mapper.TaskMapper;
import com.taskpilot.repository.ProjectRepository;
import com.taskpilot.repository.TaskRepository;
import com.taskpilot.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task business rules. A task belongs to an existing project for its whole
 * life and starts as TODO; its status changes only through
 * {@link #updateStatus}, and any transition is allowed. The assignee is
 * optional; PUT replaces title, description and assignee. Every reference is
 * resolved before anything changes, so a rejected request changes nothing.
 * Tasks are read with their project and assignee in the same statement (see
 * {@link TaskRepository}), so mapping inside the transaction adds no query.
 */
@Service
@Transactional(readOnly = true)
public class TaskService {

    private static final String RESOURCE_NAME = "Task";
    private static final String PROJECT_RESOURCE_NAME = "Project";
    private static final String ASSIGNEE_RESOURCE_NAME = "User";

    private final TaskRepository taskRepository;
    private final ProjectRepository projectRepository;
    private final UserRepository userRepository;

    public TaskService(
            TaskRepository taskRepository, ProjectRepository projectRepository, UserRepository userRepository) {
        this.taskRepository = taskRepository;
        this.projectRepository = projectRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public TaskResponse create(Long projectId, TaskRequest request) {
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException(PROJECT_RESOURCE_NAME, projectId));
        User assignee = request.assigneeId() == null ? null : getAssignee(request.assigneeId());
        Task task = taskRepository.saveAndFlush(new Task(request.title(), request.description(), project, assignee));
        return TaskMapper.toResponse(task);
    }

    /** The page is checked first, then the project; a null filter means no filter. */
    public PageResponse<TaskResponse> findByProject(
            Long projectId, TaskStatusDto status, Long assigneeId, Integer page, Integer size) {
        PageRequest pageRequest = PageRequests.of(page, size);
        if (!projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException(PROJECT_RESOURCE_NAME, projectId);
        }
        TaskStatus domainStatus = status == null ? null : TaskMapper.toDomain(status);
        return PageResponse.from(taskRepository.findByProjectFiltered(projectId, domainStatus, assigneeId, pageRequest)
                .map(TaskMapper::toResponse));
    }

    public TaskResponse findById(Long id) {
        return TaskMapper.toResponse(getTask(id));
    }

    /** A null assignee unassigns the task; the current assignee is kept without loading it again. */
    @Transactional
    public TaskResponse update(Long id, TaskRequest request) {
        Task task = getTask(id);
        User assignee = resolveAssignee(task.getAssignee(), request.assigneeId());
        task.setTitle(request.title());
        task.setDescription(request.description());
        task.setAssignee(assignee);
        return TaskMapper.toResponse(taskRepository.saveAndFlush(task));
    }

    /** Setting the current status again writes nothing, so the task keeps its update time. */
    @Transactional
    public TaskResponse updateStatus(Long id, TaskStatusDto status) {
        Task task = getTask(id);
        TaskStatus newStatus = TaskMapper.toDomain(status);
        if (task.getStatus() != newStatus) {
            task.setStatus(newStatus);
            task = taskRepository.saveAndFlush(task);
        }
        return TaskMapper.toResponse(task);
    }

    @Transactional
    public void delete(Long id) {
        Task task = getTask(id);
        taskRepository.delete(task);
        taskRepository.flush();
    }

    private Task getTask(Long id) {
        return taskRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException(RESOURCE_NAME, id));
    }

    private User resolveAssignee(User current, Long assigneeId) {
        if (assigneeId == null) {
            return null;
        }
        if (current != null && current.getId().equals(assigneeId)) {
            return current;
        }
        return getAssignee(assigneeId);
    }

    private User getAssignee(Long assigneeId) {
        return userRepository.findById(assigneeId)
                .orElseThrow(() -> new ResourceNotFoundException(ASSIGNEE_RESOURCE_NAME, assigneeId));
    }
}
