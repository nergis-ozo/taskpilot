package com.taskpilot.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

class PageResponseTests {

    @Test
    void mapsAFullPage() {
        PageResponse<String> response =
                PageResponse.from(new PageImpl<>(List.of("a", "b"), PageRequest.of(0, 2), 5));

        assertThat(response).isEqualTo(new PageResponse<>(List.of("a", "b"), 0, 2, 5, 3));
    }

    @Test
    void mapsAnEmptyResult() {
        PageResponse<String> response = PageResponse.from(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        assertThat(response).isEqualTo(new PageResponse<>(List.of(), 0, 20, 0, 0));
    }

    @Test
    void pageBeyondTheLastPageKeepsTheTotalCount() {
        PageResponse<String> response = PageResponse.from(new PageImpl<>(List.of(), PageRequest.of(5, 2), 5));

        assertThat(response).isEqualTo(new PageResponse<>(List.of(), 5, 2, 5, 3));
    }
}
