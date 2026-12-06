package com.taskpilot.dto;

/** A reference to a user inside another resource's response. */
public record UserSummary(Long id, String name) {
}
