package com.taskpilot.repository;

import com.taskpilot.domain.Project;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, Long> {

    /** Loads each project's owner in the data query; the count query has no join. */
    @Override
    @EntityGraph(attributePaths = "owner")
    Page<Project> findAll(Pageable pageable);

    /** Loads the owner in the same statement. */
    @Override
    @EntityGraph(attributePaths = "owner")
    Optional<Project> findById(Long id);

    boolean existsByOwnerId(Long ownerId);
}
