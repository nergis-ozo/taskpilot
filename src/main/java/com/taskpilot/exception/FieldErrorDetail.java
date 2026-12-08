package com.taskpilot.exception;

/** One entry of the {@code errors} array in a 400 problem response. */
public record FieldErrorDetail(String field, String message) {
}
