package com.taskpilot.mapper;

import com.taskpilot.domain.User;
import com.taskpilot.dto.UserResponse;

/** Converts users to API responses. Called only by services, inside their transaction. */
public final class UserMapper {

    private UserMapper() {
    }

    public static UserResponse toResponse(User user) {
        return new UserResponse(user.getId(), user.getName(), user.getEmail(), user.getCreatedAt(), user.getUpdatedAt());
    }
}
