package com.taskpilot.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class ProjectRepositoryTests {

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private TestEntityManager entityManager;

    @Test
    void existsByOwnerIdIsTrueForProjectOwner() {
        User owner = entityManager.persist(new User("Owner", "owner@example.com"));
        entityManager.persistAndFlush(new Project("Project", null, owner));

        assertThat(projectRepository.existsByOwnerId(owner.getId())).isTrue();
    }

    @Test
    void existsByOwnerIdIsFalseForUserWithoutProjects() {
        User user = entityManager.persistAndFlush(new User("User", "user@example.com"));

        assertThat(projectRepository.existsByOwnerId(user.getId())).isFalse();
    }
}
