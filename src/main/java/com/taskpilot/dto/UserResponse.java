package com.taskpilot.dto;

import java.time.Instant;

/** A user as returned by the API. Timestamps are UTC instants. */
public record UserResponse(Long id, String name, String email, Instant createdAt, Instant updatedAt) {
}
