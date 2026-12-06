package com.taskpilot.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Body of project creation and full replacement. The description is optional:
 * null or missing clears it, and any text up to 2000 characters is stored as
 * submitted. The owner id must be a JSON integer.
 */
public record ProjectRequest(
        @NotBlank @Size(max = 150) String name,
        @Size(max = 2000) String description,
        @NotNull @Positive @JsonDeserialize(using = JsonIntegerIdDeserializer.class) Long ownerId) {
}
