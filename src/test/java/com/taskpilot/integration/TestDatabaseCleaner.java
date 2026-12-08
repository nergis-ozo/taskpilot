package com.taskpilot.integration;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.testcontainers.mysql.MySQLContainer;

/**
 * Empties the application tables between end-to-end tests. Deleting is
 * destructive, so it runs only on a connection that has itself been proven to
 * be the running Testcontainers database: the check and the deletions use one
 * and the same JDBC connection. Any doubt fails the test before a single
 * statement is created.
 */
final class TestDatabaseCleaner {

    /** Children first, so foreign keys never block the deletion. */
    static final String[] DELETE_STATEMENTS = {"DELETE FROM tasks", "DELETE FROM projects", "DELETE FROM users"};

    private TestDatabaseCleaner() {
    }

    static void deleteAllRows(MySQLContainer container, DataSource dataSource) {
        deleteAllRows(container.isRunning(), container.getJdbcUrl(), dataSource);
    }

    static void deleteAllRows(boolean containerRunning, String containerJdbcUrl, DataSource dataSource) {
        if (!containerRunning) {
            throw new IllegalStateException("Refusing to delete: the test container is not running");
        }
        if (containerJdbcUrl == null || containerJdbcUrl.isBlank()) {
            throw new IllegalStateException("Refusing to delete: the test container has no JDBC URL");
        }
        try (Connection connection = openConnection(dataSource)) {
            if (!containerJdbcUrl.equals(urlOf(connection))) {
                throw new IllegalStateException("Refusing to delete: the active database is not the test container");
            }
            try (Statement statement = connection.createStatement()) {
                for (String sql : DELETE_STATEMENTS) {
                    statement.executeUpdate(sql);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Test database cleanup failed", e);
        }
    }

    private static Connection openConnection(DataSource dataSource) {
        try {
            return dataSource.getConnection();
        } catch (SQLException | RuntimeException e) {
            throw new IllegalStateException("Refusing to delete: the active database could not be verified", e);
        }
    }

    private static String urlOf(Connection connection) {
        try {
            return connection.getMetaData().getURL();
        } catch (SQLException | RuntimeException e) {
            throw new IllegalStateException("Refusing to delete: the active database could not be verified", e);
        }
    }
}
