package com.taskpilot.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.domain.BaseEntity;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import com.taskpilot.domain.User;
import com.taskpilot.dto.ProjectSummary;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;
import com.taskpilot.dto.UserSummary;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

class TaskMapperTests {

    private static final Instant CREATED = Instant.parse("2026-01-02T03:04:05.123456Z");
    private static final Instant UPDATED = Instant.parse("2026-01-03T03:04:05.654321Z");

    @ParameterizedTest
    @EnumSource(TaskStatusDto.class)
    void toDomainMapsEveryConstantToTheSameName(TaskStatusDto status) {
        assertThat(TaskMapper.toDomain(status).name()).isEqualTo(status.name());
    }

    @ParameterizedTest
    @EnumSource(TaskStatus.class)
    void toDtoMapsEveryConstantToTheSameName(TaskStatus status) {
        assertThat(TaskMapper.toDto(status).name()).isEqualTo(status.name());
    }

    @Test
    void apiAndDomainStatusesHaveTheSameNamesInTheSameOrder() {
        assertThat(Arrays.stream(TaskStatusDto.values()).map(Enum::name))
                .containsExactlyElementsOf(Arrays.stream(TaskStatus.values()).map(Enum::name).toList());
    }

    @Test
    void toResponseMapsEveryFieldWithProjectAndAssigneeSummaries() {
        User owner = persisted(new User("Owner", "owner@example.com"), 6L);
        User ana = persisted(new User("Ana", "ana@example.com"), 7L);
        Project apollo = persisted(new Project("Apollo", "Moon", owner), 3L);
        Task task = persisted(new Task("Launch", "Countdown", apollo, ana), 5L);
        task.setStatus(TaskStatus.IN_PROGRESS);
        ReflectionTestUtils.setField(task, "updatedAt", UPDATED);

        TaskResponse response = TaskMapper.toResponse(task);

        assertThat(response).isEqualTo(new TaskResponse(5L, "Launch", "Countdown", TaskStatusDto.IN_PROGRESS,
                new ProjectSummary(3L, "Apollo"), new UserSummary(7L, "Ana"), CREATED, UPDATED));
    }

    @Test
    void toResponseOfAnUnassignedTaskHasNoAssignee() {
        User owner = persisted(new User("Owner", "owner@example.com"), 6L);
        Project apollo = persisted(new Project("Apollo", null, owner), 3L);
        Task task = persisted(new Task("Launch", null, apollo, null), 5L);

        TaskResponse response = TaskMapper.toResponse(task);

        assertThat(response).isEqualTo(new TaskResponse(5L, "Launch", null, TaskStatusDto.TODO,
                new ProjectSummary(3L, "Apollo"), null, CREATED, CREATED));
    }

    @Test
    void projectSummaryHasOnlyIdAndName() {
        User owner = persisted(new User("Owner", "owner@example.com"), 6L);
        Project apollo = persisted(new Project("Apollo", "Moon", owner), 3L);

        assertThat(ProjectMapper.toSummary(apollo)).isEqualTo(new ProjectSummary(3L, "Apollo"));
    }

    private static <T extends BaseEntity> T persisted(T entity, long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        ReflectionTestUtils.setField(entity, "createdAt", CREATED);
        ReflectionTestUtils.setField(entity, "updatedAt", CREATED);
        return entity;
    }
}
