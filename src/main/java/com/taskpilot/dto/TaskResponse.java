package com.taskpilot.dto;

import java.time.Instant;

/** A task with its project and its optional assignee as summaries; timestamps are UTC. */
public record TaskResponse(
        Long id,
        String title,
        String description,
        TaskStatusDto status,
        ProjectSummary project,
        UserSummary assignee,
        Instant createdAt,
        Instant updatedAt) {
}
