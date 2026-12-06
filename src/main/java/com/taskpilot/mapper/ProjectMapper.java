package com.taskpilot.mapper;

import com.taskpilot.domain.Project;
import com.taskpilot.dto.ProjectResponse;

/**
 * Converts projects to API responses. Called only by services, inside their
 * transaction; the owner must already be loaded with the project.
 */
public final class ProjectMapper {

    private ProjectMapper() {
    }

    public static ProjectResponse toResponse(Project project) {
        return new ProjectResponse(project.getId(), project.getName(), project.getDescription(),
                UserMapper.toSummary(project.getOwner()), project.getCreatedAt(), project.getUpdatedAt());
    }
}
