package com.taskpilot.controller;

import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.TaskRequest;
import com.taskpilot.dto.TaskResponse;
import com.taskpilot.dto.TaskStatusDto;
import com.taskpilot.dto.TaskStatusRequest;
import com.taskpilot.service.TaskService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Task endpoints. Tasks are created and listed under their project and
 * addressed directly by id afterwards; there is no global task listing.
 * Filters and paging values are passed on unchanged; the service applies the
 * defaults and limits. Client sorting is not supported, so a {@code sort}
 * parameter is simply not bound.
 */
@RestController
@RequestMapping("/api/v1")
public class TaskController {

    static final String TASKS_PATH = "/api/v1/tasks";

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    /** The Location header is relative, so it never reflects the client's Host header. */
    @PostMapping("/projects/{projectId}/tasks")
    public ResponseEntity<TaskResponse> create(
            @PathVariable @Positive Long projectId, @Valid @RequestBody TaskRequest request) {
        TaskResponse created = taskService.create(projectId, request);
        return ResponseEntity.created(URI.create(TASKS_PATH + "/" + created.id())).body(created);
    }

    @GetMapping("/projects/{projectId}/tasks")
    public PageResponse<TaskResponse> findByProject(@PathVariable @Positive Long projectId,
            @RequestParam(required = false) TaskStatusDto status,
            @RequestParam(required = false) @Positive Long assigneeId,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return taskService.findByProject(projectId, status, assigneeId, page, size);
    }

    @GetMapping("/tasks/{id}")
    public TaskResponse findById(@PathVariable @Positive Long id) {
        return taskService.findById(id);
    }

    @PutMapping("/tasks/{id}")
    public TaskResponse update(@PathVariable @Positive Long id, @Valid @RequestBody TaskRequest request) {
        return taskService.update(id, request);
    }

    @PatchMapping("/tasks/{id}/status")
    public TaskResponse updateStatus(@PathVariable @Positive Long id, @Valid @RequestBody TaskStatusRequest request) {
        return taskService.updateStatus(id, request.status());
    }

    @DeleteMapping("/tasks/{id}")
    public ResponseEntity<Void> delete(@PathVariable @Positive Long id) {
        taskService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
