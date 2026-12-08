package com.taskpilot.mapper;

import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;

/**
 * Converts tasks to API responses and statuses between the API and the domain.
 * Called only by services, inside their transaction; the project and the
 * assignee must already be loaded with the task. The status switches have no
 * default branch, so a constant added to one enum only breaks compilation.
 */
public final class TaskMapper {

    private TaskMapper() {
    }

    public static TaskResponse toResponse(Task task) {
        return new TaskResponse(task.getId(), task.getTitle(), task.getDescription(), toDto(task.getStatus()),
                ProjectMapper.toSummary(task.getProject()),
                task.getAssignee() == null ? null : UserMapper.toSummary(task.getAssignee()),
                task.getCreatedAt(), task.getUpdatedAt());
    }

    public static TaskStatus toDomain(TaskStatusDto status) {
        return switch (status) {
            case TODO -> TaskStatus.TODO;
            case IN_PROGRESS -> TaskStatus.IN_PROGRESS;
            case DONE -> TaskStatus.DONE;
        };
    }

    public static TaskStatusDto toDto(TaskStatus status) {
        return switch (status) {
            case TODO -> TaskStatusDto.TODO;
            case IN_PROGRESS -> TaskStatusDto.IN_PROGRESS;
            case DONE -> TaskStatusDto.DONE;
        };
    }
}
