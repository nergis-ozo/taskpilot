package com.taskpilot.repository;

import com.taskpilot.domain.Task;
import com.taskpilot.domain.TaskStatus;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TaskRepository extends JpaRepository<Task, Long> {

    /**
     * Tasks of one project, optionally filtered by status and assignee. The
     * assignee is always left-joined, so unassigned tasks are kept unless an
     * assignee filter is given.
     */
    @Query(value = """
            select t from Task t
              join fetch t.project p
              left join fetch t.assignee a
            where p.id = :projectId
              and (:status is null or t.status = :status)
              and (:assigneeId is null or a.id = :assigneeId)
            """,
            countQuery = """
            select count(t) from Task t
              left join t.assignee a
            where t.project.id = :projectId
              and (:status is null or t.status = :status)
              and (:assigneeId is null or a.id = :assigneeId)
            """)
    Page<Task> findByProjectFiltered(Long projectId, TaskStatus status, Long assigneeId, Pageable pageable);

    /** Loads the project and the optional assignee in the same statement. */
    @Override
    @EntityGraph(attributePaths = {"project", "assignee"})
    Optional<Task> findById(Long id);

    boolean existsByProjectId(Long projectId);

    boolean existsByAssigneeId(Long assigneeId);
}
