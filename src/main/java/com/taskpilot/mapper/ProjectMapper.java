package com.taskpilot.mapper;

import com.taskpilot.domain.Project;
import com.taskpilot.dto.ProjectResponse;
import com.taskpilot.dto.ProjectSummary;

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

    /** The reference to a project inside another resource's response. */
    public static ProjectSummary toSummary(Project project) {
        return new ProjectSummary(project.getId(), project.getName());
    }
}
