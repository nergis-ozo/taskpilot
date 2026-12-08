package com.taskpilot.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Body of task creation and full replacement. A task has no status and no
 * project here: the status changes only through its own endpoint, and the
 * project is fixed at creation by the URL. The description is optional and
 * stored as submitted. The assignee is optional: null or missing means
 * unassigned, and the id must be a JSON integer.
 */
public record TaskRequest(
        @NotBlank @Size(max = 200) String title,
        @Size(max = 5000) String description,
        @Positive @JsonDeserialize(using = JsonIntegerIdDeserializer.class) Long assigneeId) {
}
