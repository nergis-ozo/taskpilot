package com.taskpilot.dto;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Reads a task status in a request body only from a JSON string that equals a
 * constant name exactly. Jackson's default would also accept numbers such as
 * {@code 1}, numeric strings such as {@code "1"} and names with surrounding
 * spaces; all of these, other cases and every other token are rejected here,
 * with the enum as target type so that the exception handler lists the allowed
 * names. JSON {@code null} is left to Bean Validation. The global Jackson
 * configuration is not changed.
 */
public final class TaskStatusDtoDeserializer extends StdDeserializer<TaskStatusDto> {

    public TaskStatusDtoDeserializer() {
        super(TaskStatusDto.class);
    }

    @Override
    public TaskStatusDto deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            return (TaskStatusDto) context.handleUnexpectedToken(TaskStatusDto.class, parser);
        }
        String text = parser.getString();
        for (TaskStatusDto status : TaskStatusDto.values()) {
            if (status.name().equals(text)) {
                return status;
            }
        }
        return (TaskStatusDto) context.handleWeirdStringValue(TaskStatusDto.class, text, "not an accepted status");
    }
}
