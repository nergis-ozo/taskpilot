package com.taskpilot.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskpilot.TestcontainersConfiguration;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

/**
 * Compares the column mapping Hibernate actually uses with the columns created
 * by the Flyway migrations. Schema validation alone does not check lengths or
 * nullability.
 */
@DataJpaTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class EntityMappingTests {

    private static final List<Class<?>> ENTITIES = List.of(User.class, Project.class, Task.class);

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private TestEntityManager entityManager;

    @Test
    void mappedColumnsMatchDatabaseColumns() {
        List<?> rows = entityManager.getEntityManager().createNativeQuery("""
                SELECT CONCAT_WS(' ', CONCAT(TABLE_NAME, '.', COLUMN_NAME), COLUMN_TYPE,
                    IF(IS_NULLABLE = 'YES', 'NULL', 'NOT NULL'))
                FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('users', 'projects', 'tasks')
                """).getResultList();
        List<String> databaseColumns = rows.stream().map(String.class::cast).toList();

        assertThat(mappedColumns(column -> true))
                .hasSize(19)
                .containsExactlyInAnyOrderElementsOf(databaseColumns);
    }

    /** Identifiers are left out: Hibernate never updates them, but reports their column as updatable. */
    @Test
    void onlyCreationTimesAndTaskProjectAreNotUpdatable() {
        assertThat(mappedAttributeColumns(column -> !column.isUpdateable()))
                .containsExactlyInAnyOrder(
                        "users.created_at datetime(6) NOT NULL",
                        "projects.created_at datetime(6) NOT NULL",
                        "tasks.created_at datetime(6) NOT NULL",
                        "tasks.project_id bigint NOT NULL");
    }

    private List<String> mappedColumns(Predicate<SelectableMapping> filter) {
        List<String> columns = new ArrayList<>();
        for (Class<?> entity : ENTITIES) {
            descriptor(entity).getIdentifierMapping().forEachSelectable((index, column) -> add(columns, column, filter));
        }
        columns.addAll(mappedAttributeColumns(filter));
        return columns;
    }

    private List<String> mappedAttributeColumns(Predicate<SelectableMapping> filter) {
        List<String> columns = new ArrayList<>();
        for (Class<?> entity : ENTITIES) {
            descriptor(entity).forEachAttributeMapping(attribute ->
                    attribute.forEachSelectable((index, column) -> add(columns, column, filter)));
        }
        return columns;
    }

    private EntityMappingType descriptor(Class<?> entity) {
        return entityManagerFactory.unwrap(SessionFactoryImplementor.class)
                .getMappingMetamodel()
                .getEntityDescriptor(entity);
    }

    private static void add(List<String> columns, SelectableMapping column, Predicate<SelectableMapping> filter) {
        if (filter.test(column)) {
            columns.add(String.join(" ",
                    column.getContainingTableExpression() + "." + column.getSelectionExpression(),
                    sqlType(column),
                    column.isNullable() ? "NULL" : "NOT NULL"));
        }
    }

    private static String sqlType(SelectableMapping column) {
        int typeCode = column.getJdbcMapping().getJdbcType().getDdlTypeCode();
        return switch (typeCode) {
            case Types.BIGINT -> "bigint";
            case Types.VARCHAR -> "varchar(" + column.getLength() + ")";
            // Hibernate's default JDBC type for Instant, stored in a DATETIME column.
            case SqlTypes.TIMESTAMP_UTC -> "datetime(" + column.getTemporalPrecision() + ")";
            default -> "unexpected JDBC type " + typeCode;
        };
    }
}
