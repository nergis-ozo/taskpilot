package com.taskpilot.repository;

import com.taskpilot.domain.User;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Email comparisons rely on the column's case- and accent-insensitive
 * collation, so the lookups need no case conversion.
 */
public interface UserRepository extends JpaRepository<User, Long> {

    boolean existsByEmail(String email);

    boolean existsByEmailAndIdNot(String email, Long id);
}
