package com.taskpilot.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskpilot.TestcontainersConfiguration;
import com.taskpilot.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class UserRepositoryTests {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TestEntityManager entityManager;

    private User ana;

    @BeforeEach
    void setUp() {
        ana = entityManager.persistAndFlush(new User("Ana", "ana@example.com"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ana@example.com", "ANA@Example.com", "aná@example.com"})
    void existsByEmailMatchesEquivalentEmail(String email) {
        assertThat(userRepository.existsByEmail(email)).isTrue();
    }

    @Test
    void existsByEmailIsFalseForUnknownEmail() {
        assertThat(userRepository.existsByEmail("bob@example.com")).isFalse();
    }

    @Test
    void existsByEmailAndIdNotIgnoresTheUsersOwnEmail() {
        assertThat(userRepository.existsByEmailAndIdNot("ANA@example.com", ana.getId())).isFalse();
    }

    @Test
    void existsByEmailAndIdNotFindsAnotherUsersEmail() {
        User bob = entityManager.persistAndFlush(new User("Bob", "bob@example.com"));

        assertThat(userRepository.existsByEmailAndIdNot("ANA@example.com", bob.getId())).isTrue();
    }

    @Test
    void savingDuplicateEmailFailsOnFlush() {
        assertThatThrownBy(() -> userRepository.saveAndFlush(new User("Other Ana", "ANA@example.com")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_users_email");
    }
}
