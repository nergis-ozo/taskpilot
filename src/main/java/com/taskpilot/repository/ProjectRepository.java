package com.taskpilot.repository;

import com.taskpilot.domain.Project;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    boolean existsByOwnerId(Long ownerId);
}
