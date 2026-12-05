package com.taskpilot;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.testcontainers.mysql.MySQLContainer;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TaskPilotApplicationTests {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MySQLContainer mysqlContainer;

    @Autowired
    private Flyway flyway;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void contextLoads() {
        assertThat(context).isNotNull();
    }

    @Test
    void dataSourceTargetsIsolatedTestcontainersMySql84() throws SQLException {
        assertThat(mysqlContainer.isRunning()).isTrue();

        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();

            assertThat(metaData.getDatabaseProductName()).isEqualTo("MySQL");
            assertThat(metaData.getDatabaseProductVersion()).startsWith("8.4");
            assertThat(metaData.getURL()).startsWith("jdbc:mysql://"
                    + mysqlContainer.getHost() + ":" + mysqlContainer.getMappedPort(3306) + "/");
            assertThat(connection.getCatalog()).isEqualTo(mysqlContainer.getDatabaseName());

            try (Statement statement = connection.createStatement();
                    ResultSet resultSet = statement.executeQuery("SELECT @@hostname")) {
                assertThat(resultSet.next()).isTrue();
                assertThat(mysqlContainer.getContainerId()).startsWith(resultSet.getString(1));
            }
        }
    }

    @Test
    void flywayAppliesAllMigrations() {
        assertThat(flyway.info().applied())
                .extracting(migration -> migration.getVersion().getVersion())
                .containsExactly("1", "2", "3");
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    void hibernateIsInitializedWithSchemaValidation() {
        assertThat(entityManagerFactory.isOpen()).isTrue();
        assertThat(entityManagerFactory.getProperties())
                .containsEntry("hibernate.hbm2ddl.auto", "validate");
    }

    @Test
    void hibernateUsesUtcForJdbcTimestamps() {
        assertThat(entityManagerFactory.getProperties()).containsEntry("hibernate.jdbc.time_zone", "UTC");
    }

    @Test
    void openSessionInViewIsDisabled() {
        assertThat(context.getBeanNamesForType(OpenEntityManagerInViewInterceptor.class)).isEmpty();
    }
}
