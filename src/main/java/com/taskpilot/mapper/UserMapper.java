package com.taskpilot.mapper;

import com.taskpilot.domain.User;
import com.taskpilot.dto.UserResponse;
import com.taskpilot.dto.UserSummary;

/** Converts users to API responses. Called only by services, inside their transaction. */
public final class UserMapper {

    private UserMapper() {
    }

    public static UserResponse toResponse(User user) {
        return new UserResponse(user.getId(), user.getName(), user.getEmail(), user.getCreatedAt(), user.getUpdatedAt());
    }

    /** The reference to a user inside another resource's response. */
    public static UserSummary toSummary(User user) {
        return new UserSummary(user.getId(), user.getName());
    }
}
