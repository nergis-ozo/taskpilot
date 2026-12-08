package com.taskpilot.controller;

import com.taskpilot.dto.PageResponse;
import com.taskpilot.dto.UserRequest;
import com.taskpilot.dto.UserResponse;
import com.taskpilot.service.UserService;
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
 * User endpoints. Paging values are passed on unchanged; the service applies
 * the defaults and limits. Client sorting is not supported, so a {@code sort}
 * parameter is simply not bound.
 */
@RestController
@RequestMapping(UserController.BASE_PATH)
public class UserController {

    static final String BASE_PATH = "/api/v1/users";

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    /** The Location header is relative, so it never reflects the client's Host header. */
    @PostMapping
    public ResponseEntity<UserResponse> create(@Valid @RequestBody UserRequest request) {
        UserResponse created = userService.create(request);
        return ResponseEntity.created(URI.create(BASE_PATH + "/" + created.id())).body(created);
    }

    @GetMapping
    public PageResponse<UserResponse> findAll(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return userService.findAll(page, size);
    }

    @GetMapping("/{id}")
    public UserResponse findById(@PathVariable @Positive Long id) {
        return userService.findById(id);
    }

    @PutMapping("/{id}")
    public UserResponse update(@PathVariable @Positive Long id, @Valid @RequestBody UserRequest request) {
        return userService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable @Positive Long id) {
        userService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
