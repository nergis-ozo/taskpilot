package com.taskpilot.service;

import com.taskpilot.exception.InvalidRequestParameterException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * Builds the page request for every list endpoint. A missing or negative page
 * becomes 0, a missing or nonpositive size becomes 20, a size above 100
 * becomes 100, and results are always sorted by id ascending. A page whose
 * offset (page times size) exceeds what the database query accepts is
 * rejected; it is never silently changed.
 */
final class PageRequests {

    static final int DEFAULT_PAGE_SIZE = 20;
    static final int MAX_PAGE_SIZE = 100;

    /** Spring Data JPA passes the offset to the query as an int. */
    static final long MAX_OFFSET = Integer.MAX_VALUE;

    private static final Sort ID_ASCENDING = Sort.by(Sort.Direction.ASC, "id");

    private PageRequests() {
    }

    static PageRequest of(Integer page, Integer size) {
        int pageNumber = page == null || page < 0 ? 0 : page;
        int pageSize = size == null || size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        long offset = (long) pageNumber * pageSize;
        if (offset > MAX_OFFSET) {
            throw new InvalidRequestParameterException("page");
        }
        return PageRequest.of(pageNumber, pageSize, ID_ASCENDING);
    }
}
