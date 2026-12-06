package com.taskpilot.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.Project;
import com.taskpilot.domain.User;
import com.taskpilot.dto.ProjectResponse;
import com.taskpilot.mapper.ProjectMapper;
import jakarta.persistence.EntityManagerFactory;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.Hibernate;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class ProjectRepositoryTests {

    private static final int PROJECT_COUNT = 4;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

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

    /** A full page with more data behind it: one data statement with the owners, one count statement. */
    @Test
    void pageLoadsEveryOwnerInTheDataQueryAndMappingAddsNoStatement() {
        List<Long> ids = persistProjectsWithDistinctOwners();
        Statistics statistics = cleanSessionAndResetStatistics();

        Page<Project> page = projectRepository.findAll(PageRequest.of(0, 3, Sort.by("id")));
        long queryStatements = statistics.getPrepareStatementCount();

        assertThat(page.getContent()).extracting(Project::getId).containsExactlyElementsOf(ids.subList(0, 3));
        assertThat(page.getTotalElements()).isEqualTo(PROJECT_COUNT);
        assertThat(page.getContent()).allSatisfy(project -> assertThat(Hibernate.isInitialized(project.getOwner())).isTrue());
        assertThat(queryStatements).isEqualTo(2);

        List<ProjectResponse> responses = page.getContent().stream().map(ProjectMapper::toResponse).toList();

        assertThat(responses).extracting(response -> response.owner().name())
                .containsExactly("Owner 0", "Owner 1", "Owner 2");
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(queryStatements);
        System.out.println("Project page statements: " + queryStatements);
    }

    /**
     * All rows fit on the first page, so Spring Data derives the total without a count
     * query: exactly one statement, which also loads every owner.
     */
    @Test
    void pageWithoutRequiredCountNeedsAtMostTwoStatementsAndNoneForOwners() {
        persistProjectsWithDistinctOwners();
        Statistics statistics = cleanSessionAndResetStatistics();

        Page<Project> page = projectRepository.findAll(PageRequest.of(0, 20, Sort.by("id")));
        long queryStatements = statistics.getPrepareStatementCount();
        List<ProjectResponse> responses = page.getContent().stream().map(ProjectMapper::toResponse).toList();

        assertThat(responses).extracting(response -> response.owner().name())
                .containsExactly("Owner 0", "Owner 1", "Owner 2", "Owner 3");
        assertThat(page.getTotalElements()).isEqualTo(PROJECT_COUNT);
        assertThat(queryStatements).isEqualTo(1);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(queryStatements);
        System.out.println("Project single-page statements: " + queryStatements);
    }

    @Test
    void findByIdLoadsTheOwnerInOneStatementAndMappingAddsNoStatement() {
        List<Long> ids = persistProjectsWithDistinctOwners();
        Statistics statistics = cleanSessionAndResetStatistics();

        Project project = projectRepository.findById(ids.get(2)).orElseThrow();

        assertThat(Hibernate.isInitialized(project.getOwner())).isTrue();
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);

        ProjectResponse response = ProjectMapper.toResponse(project);

        assertThat(response.owner().name()).isEqualTo("Owner 2");
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }

    /** Projects 0..3, each with its own owner, in ascending id order. */
    private List<Long> persistProjectsWithDistinctOwners() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < PROJECT_COUNT; i++) {
            User owner = entityManager.persist(new User("Owner " + i, "owner-" + i + "@example.com"));
            ids.add(entityManager.persist(new Project("Project " + i, null, owner)).getId());
        }
        return ids;
    }

    /** Nothing loaded earlier may serve the measured query: flush, clear, then count from zero. */
    private Statistics cleanSessionAndResetStatistics() {
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        return statistics;
    }
}
