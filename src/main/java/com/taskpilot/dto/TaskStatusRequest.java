package com.taskpilot.dto;

import jakarta.validation.constraints.NotNull;

/** Body of a status change. */
public record TaskStatusRequest(@NotNull TaskStatusDto status) {
}
