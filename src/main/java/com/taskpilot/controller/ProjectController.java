package com.taskpilot.controller;

import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.ProjectRequest;
import com.taskpilot.dto.ProjectResponse;
import com.taskpilot.service.ProjectService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Project endpoints. Paging values are passed on unchanged; the service applies
 * the defaults and limits. Client sorting is not supported, so a {@code sort}
 * parameter is simply not bound.
 */
@RestController
@RequestMapping(ProjectController.BASE_PATH)
public class ProjectController {

    static final String BASE_PATH = "/api/v1/projects";

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    /** The Location header is relative, so it never reflects the client's Host header. */
    @PostMapping
    public ResponseEntity<ProjectResponse> create(@Valid @RequestBody ProjectRequest request) {
        ProjectResponse created = projectService.create(request);
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.id())).body(created);
    }

    @GetMapping
    public PageResponse<ProjectResponse> findAll(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return projectService.findAll(page, size);
    }

    @GetMapping("/{id}")
    public ProjectResponse findById(@PathVariable @Positive Long id) {
        return projectService.findById(id);
    }

    @PutMapping("/{id}")
    public ProjectResponse update(@PathVariable @Positive Long id, @Valid @RequestBody ProjectRequest request) {
        return projectService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable @Positive Long id) {
        projectService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
