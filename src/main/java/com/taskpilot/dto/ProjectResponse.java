package com.taskpilot.dto;

import java.time.Instant;

/** A project with its owner as a summary; timestamps are UTC. */
public record ProjectResponse(
        Long id, String name, String description, UserSummary owner, Instant createdAt, Instant updatedAt) {
}
