package com.taskpilot.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskpilot.exception.InvalidRequestParameterException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class PageRequestsTests {

    private static final Sort ID_ASCENDING = Sort.by(Sort.Direction.ASC, "id");

    @Test
    void missingValuesGiveFirstPageWithDefaultSize() {
        PageRequest request = PageRequests.of(null, null);

        assertThat(request.getPageNumber()).isZero();
        assertThat(request.getPageSize()).isEqualTo(20);
        assertThat(request.getSort()).isEqualTo(ID_ASCENDING);
    }

    @Test
    void missingSizeAloneBecomesDefaultSize() {
        PageRequest request = PageRequests.of(3, null);

        assertThat(request.getPageNumber()).isEqualTo(3);
        assertThat(request.getPageSize()).isEqualTo(20);
    }

    @Test
    void missingPageAloneBecomesFirstPage() {
        PageRequest request = PageRequests.of(null, 50);

        assertThat(request.getPageNumber()).isZero();
        assertThat(request.getPageSize()).isEqualTo(50);
    }

    /** The largest offset the database query accepts is Integer.MAX_VALUE. */
    @ParameterizedTest
    @CsvSource({
        "21474836, 100, 2147483600",
        "107374182, , 2147483640",
        "2147483647, 1, 2147483647",
        "1073741823, 2, 2147483646"})
    void largestSupportedOffsetIsAccepted(int page, Integer size, long expectedOffset) {
        assertThat(PageRequests.of(page, size).getOffset()).isEqualTo(expectedOffset);
    }

    @ParameterizedTest
    @CsvSource({
        "21474837, 100",
        "107374183, ",
        "1073741824, 2",
        "2147483647, 100",
        "2147483647, 2147483647",
        "2147483647, "})
    void offsetBeyondTheSupportedRangeIsRejectedAsInvalidPage(int page, Integer size) {
        assertThatThrownBy(() -> PageRequests.of(page, size))
                .isInstanceOf(InvalidRequestParameterException.class)
                .extracting(e -> ((InvalidRequestParameterException) e).getParameterName())
                .isEqualTo("page");
    }

    @ParameterizedTest
    @CsvSource({"-1, 0", "-100, 0", "0, 0", "3, 3"})
    void negativePageBecomesFirstPage(int page, int expectedPage) {
        assertThat(PageRequests.of(page, 20).getPageNumber()).isEqualTo(expectedPage);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -5, Integer.MIN_VALUE})
    void nonpositiveSizeBecomesDefaultSize(int size) {
        assertThat(PageRequests.of(0, size).getPageSize()).isEqualTo(20);
    }

    @ParameterizedTest
    @CsvSource({"101, 100", "1000, 100", "2147483647, 100"})
    void sizeAboveMaximumIsCapped(int size, int expectedSize) {
        assertThat(PageRequests.of(0, size).getPageSize()).isEqualTo(expectedSize);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 20, 99, 100})
    void sizeWithinLimitsIsKept(int size) {
        assertThat(PageRequests.of(0, size).getPageSize()).isEqualTo(size);
    }

    @ParameterizedTest
    @CsvSource({"0, 20", "-1, 0", "5, 1000"})
    void resultsAreAlwaysSortedByIdAscending(int page, int size) {
        assertThat(PageRequests.of(page, size).getSort()).isEqualTo(ID_ASCENDING);
    }
}
