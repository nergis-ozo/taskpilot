package com.taskpilot.integration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;

/**
 * The safety check and the deletions use one and the same connection, and the
 * check fails closed: no statement can run on an unverified connection. No
 * database is involved.
 */
class TestDatabaseCleanerTests {

    private static final String CONTAINER_URL = "jdbc:mysql://localhost:49153/test";

    private final DataSource dataSource = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final DatabaseMetaData metaData = mock(DatabaseMetaData.class);
    private final Statement statement = mock(Statement.class);

    @BeforeEach
    void connectDataSource() throws SQLException {
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metaData);
        when(connection.createStatement()).thenReturn(statement);
    }

    @Test
    void verifiedConnectionDeletesChildTablesFirstOnThatSameConnection() throws SQLException {
        when(metaData.getURL()).thenReturn(CONTAINER_URL);

        TestDatabaseCleaner.deleteAllRows(true, CONTAINER_URL, dataSource);

        verify(dataSource, times(1)).getConnection();
        InOrder order = inOrder(metaData, statement, connection);
        order.verify(metaData).getURL();
        order.verify(statement).executeUpdate("DELETE FROM tasks");
        order.verify(statement).executeUpdate("DELETE FROM projects");
        order.verify(statement).executeUpdate("DELETE FROM users");
        order.verify(statement).close();
        order.verify(connection).close();
        verifyNoMoreInteractions(statement);
    }

    /** T3: a failing DELETE stops the cleanup, surfaces as a failure and still closes every JDBC resource. */
    @Test
    void failingDeleteStopsTheRemainingDeletesAndClosesResources() throws SQLException {
        when(metaData.getURL()).thenReturn(CONTAINER_URL);
        SQLException failure = new SQLException("lock wait timeout");
        when(statement.executeUpdate("DELETE FROM projects")).thenThrow(failure);

        assertThatThrownBy(() -> TestDatabaseCleaner.deleteAllRows(true, CONTAINER_URL, dataSource))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Test database cleanup failed")
                .hasCause(failure);

        InOrder order = inOrder(statement, connection);
        order.verify(statement).executeUpdate("DELETE FROM tasks");
        order.verify(statement).executeUpdate("DELETE FROM projects");
        order.verify(statement).close();
        order.verify(connection).close();
        verify(statement, never()).executeUpdate("DELETE FROM users");
        verifyNoMoreInteractions(statement);
        verify(dataSource, times(1)).getConnection();
    }

    /** F2: an unverified connection can never run destructive SQL. */
    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:mysql://localhost:3306/taskpilot_db",
        "jdbc:mysql://localhost:49153/taskpilot_db",
        "jdbc:mysql://127.0.0.1:49153/test",
        "jdbc:mysql://localhost:49153/test?allowMultiQueries=true"})
    void mismatchingConnectionCannotExecuteDestructiveSql(String activeUrl) throws SQLException {
        when(metaData.getURL()).thenReturn(activeUrl);

        assertRefused("Refusing to delete: the active database is not the test container");
    }

    @Test
    void connectionWithoutUrlCannotExecuteDestructiveSql() throws SQLException {
        when(metaData.getURL()).thenReturn(null);

        assertRefused("Refusing to delete: the active database is not the test container");
    }

    @Test
    void failingUrlLookupCannotExecuteDestructiveSql() throws SQLException {
        when(metaData.getURL()).thenThrow(new SQLException("metadata unavailable"));

        assertRefused("Refusing to delete: the active database could not be verified");
    }

    @Test
    void failingMetadataCannotExecuteDestructiveSql() throws SQLException {
        when(connection.getMetaData()).thenThrow(new IllegalStateException("driver failure"));

        assertRefused("Refusing to delete: the active database could not be verified");
    }

    @Test
    void unavailableConnectionPreventsEveryDelete() throws SQLException {
        when(dataSource.getConnection()).thenThrow(new SQLException("connection refused"));

        assertThatThrownBy(() -> TestDatabaseCleaner.deleteAllRows(true, CONTAINER_URL, dataSource))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Refusing to delete: the active database could not be verified");
        verifyNoInteractions(connection, statement);
    }

    @Test
    void stoppedContainerPreventsEveryDelete() {
        assertThatThrownBy(() -> TestDatabaseCleaner.deleteAllRows(false, CONTAINER_URL, dataSource))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Refusing to delete: the test container is not running");
        verifyNoInteractions(dataSource, connection, statement);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void missingOrBlankContainerUrlPreventsEveryDelete(String containerUrl) {
        assertThatThrownBy(() -> TestDatabaseCleaner.deleteAllRows(true, containerUrl, dataSource))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Refusing to delete: the test container has no JDBC URL");
        verifyNoInteractions(dataSource, connection, statement);
    }

    /** Checks the refusal message and that no statement was ever created on any connection. */
    private void assertRefused(String message) throws SQLException {
        assertThatThrownBy(() -> TestDatabaseCleaner.deleteAllRows(true, CONTAINER_URL, dataSource))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(message);
        verify(connection, never()).createStatement();
        verify(connection, never()).prepareStatement(anyString());
        verify(connection, never()).prepareCall(anyString());
        verifyNoInteractions(statement);
        verify(connection).close();
    }
}
