package com.taskpilot.dto;

import java.util.List;
import org.springframework.data.domain.Page;

/**
 * One page of results. Services convert entities to DTOs with
 * {@code page.map(...)} before calling {@link #from(Page)}, so no entity
 * reaches the API.
 */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public PageResponse {
        content = List.copyOf(content);
    }

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
