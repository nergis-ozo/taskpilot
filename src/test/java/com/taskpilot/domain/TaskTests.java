package com.taskpilot.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TaskTests {

    private final Project project = new Project("Project", null, new User("Owner", "owner@example.com"));

    @Test
    void newTaskStartsWithTodoStatus() {
        Task task = new Task("Task", null, project, new User("Assignee", "assignee@example.com"));

        assertThat(task.getStatus()).isEqualTo(TaskStatus.TODO);
    }

    @Test
    void newTaskCanBeUnassigned() {
        Task task = new Task("Task", null, project, null);

        assertThat(task.getAssignee()).isNull();
        assertThat(task.getProject()).isSameAs(project);
    }
}
