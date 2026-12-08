package com.taskpilot.dto;

import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * Task status in the API. Request bodies accept only the exact constant names
 * (see {@link TaskStatusDtoDeserializer}); query parameters use Spring's
 * standard enum conversion.
 */
@JsonDeserialize(using = TaskStatusDtoDeserializer.class)
public enum TaskStatusDto {
    TODO,
    IN_PROGRESS,
    DONE
}
