/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.sql.language;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.sql.DataSource;

import org.eclipse.daanse.mdx.parser.api.MdxParser;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.db.DatabaseSchema;
import org.eclipse.daanse.olap.api.function.FunctionService;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.element.db.DatabaseColumnImpl;
import org.eclipse.daanse.olap.element.db.DatabaseSchemaImpl;
import org.eclipse.daanse.olap.element.db.DatabaseTableImpl;
import org.eclipse.daanse.olap.exceptions.FailedToParseQueryException;
import org.eclipse.daanse.sql.guard.api.SqlGuard;
import org.eclipse.daanse.sql.guard.api.SqlGuardFactory;
import org.eclipse.daanse.sql.guard.api.elements.DatabaseCatalog;
import org.eclipse.daanse.sql.guard.api.exception.UnallowedStatementTypeGuardException;
import org.eclipse.daanse.sql.guard.api.exception.UnparsableStatementGuardException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** SQL runs over a relational context as its guard lets it through, for the role of the connection. */
class SqlStatementLanguageTest {

    private static final String SQL = "select * from customer";

    private final RelationalContext<?> context = mock(RelationalContext.class);
    private final Connection connection = mock(Connection.class);
    private final CatalogReader reader = mock(CatalogReader.class);
    private final DatabaseSchema schema = mock(DatabaseSchema.class);
    private final SqlGuardFactory guards = mock(SqlGuardFactory.class);
    private final SqlGuard guard = mock(SqlGuard.class);
    private final DataSource dataSource = mock(DataSource.class);
    private final java.sql.Connection jdbc = mock(java.sql.Connection.class);
    private final SqlStatementLanguage language = new SqlStatementLanguage(context);

    @BeforeEach
    void setUp() throws Exception {
        when(context.getName()).thenReturn("structure.AShopOfTwoCities");
        when(context.getSqlGuardFactory()).thenReturn(Optional.of(guards));
        when(context.getDataSource()).thenReturn(dataSource);
        when(context.getFunctionService()).thenReturn(mock(FunctionService.class));
        mdxReadsNothing();
        when(connection.getCatalogReader()).thenReturn(reader);
        when(reader.getDatabaseSchemas()).thenAnswer(call -> List.of(schema));
        when(schema.getName()).thenReturn("main");
        when(dataSource.getConnection()).thenReturn(jdbc);
        when(jdbc.getCatalog()).thenReturn("memory");
        when(jdbc.getSchema()).thenReturn("main");
        when(guards.create(anyString(), anyString(), any(), anyList(), any())).thenReturn(guard);
        when(guard.guard(anyString())).thenReturn("SELECT 1");
    }

    private void mdxReadsNothing() {
        when(context.getMdxParserProvider()).thenReturn((text, words) -> {
            throw new IllegalStateException("no MDX");
        });
    }

    private void mdxReadsEverything() {
        when(context.getMdxParserProvider()).thenReturn((text, words) -> mock(MdxParser.class));
    }

    private DatabaseCatalog guardedCatalog(String catalogName, String schemaName) {
        ArgumentCaptor<DatabaseCatalog> guarded = ArgumentCaptor.forClass(DatabaseCatalog.class);
        verify(guards).create(eq(catalogName), eq(schemaName), guarded.capture(), anyList(), any());
        return guarded.getValue();
    }

    @Nested
    class WhichStatementsItAccepts {

        @Test
        void aTextThatReadsAsSql() {
            assertThat(language.accepts(SQL)).isTrue();
            assertThat(language.accepts("SELECT {[Measures].[Amount]} ON 0 FROM [Sales]")).isFalse();
        }

        @Test
        void nothingWithoutAGuard() {
            when(context.getSqlGuardFactory()).thenReturn(Optional.empty());

            assertThat(language.accepts(SQL)).isFalse();
        }

        /** MDX has an asterisk for its axes, so both parsers read this one. */
        @Test
        void aTextBothReadIsSql() {
            mdxReadsEverything();

            assertThat(language.accepts(SQL)).isTrue();
        }

        @Test
        void aTextTheGuardRefusesForAnotherReasonThanItsSyntaxIsSql() throws Exception {
            mdxReadsEverything();
            when(guard.guard(anyString())).thenThrow(new UnallowedStatementTypeGuardException("not permitted"));

            assertThat(language.accepts(SQL)).isTrue();
        }

        @Test
        void aTextOnlyTheMdxParserReadsIsMdx() throws Exception {
            mdxReadsEverything();
            when(guard.guard(anyString())).thenThrow(new UnparsableStatementGuardException());

            assertThat(language.accepts("SELECT {[Measures].[Amount]} ON AXIS(0) FROM Sales")).isFalse();
        }

        /** It is refused with the reason of the guard, since its words are SQL. */
        @Test
        void aTextNeitherReadsIsSql() throws Exception {
            when(guard.guard(anyString())).thenThrow(new UnparsableStatementGuardException());

            assertThat(language.accepts("select from where")).isTrue();
        }
    }

    @Nested
    class WhatTheGuardIsTold {

        /** The OLAP catalog's name may hold a dot, which the guard reads as a qualifier. */
        @Test
        void theDatabasesCatalogAndTheSchemaTheConnectionIsIn() {
            language.guarded(connection, SQL);

            assertThat(guardedCatalog("memory", "main").getName()).isEqualTo("memory");
        }

        @Test
        void aTableOfAnUnnamedSchemaStandsInTheSchemaTheConnectionIsIn() {
            DatabaseColumnImpl id = new DatabaseColumnImpl();
            id.setName("id");
            DatabaseTableImpl customer = new DatabaseTableImpl();
            customer.setName("customer");
            customer.setDbColumns(List.of(id));
            DatabaseSchemaImpl unnamed = new DatabaseSchemaImpl();
            unnamed.setDbTables(List.of(customer));
            when(reader.getDatabaseSchemas()).thenAnswer(call -> List.of(unnamed));

            language.guarded(connection, "SELECT COUNT(*) FROM customer");

            DatabaseCatalog guarded = guardedCatalog("memory", "main");
            assertThat(guarded.getDatabaseSchemas()).extracting("name").containsExactly("main");
            assertThat(guarded.getDatabaseSchemas().get(0).getDatabaseTables()).extracting("name")
                    .containsExactly("customer");
        }

        @Test
        void theSingleSchemaOfTheCatalogWhereTheDriverNamesNone() throws Exception {
            when(jdbc.getCatalog()).thenReturn(null);
            when(jdbc.getSchema()).thenReturn(null);
            when(schema.getName()).thenReturn("public");

            language.guarded(connection, SQL);

            assertThat(guardedCatalog("", "public").getName()).isEmpty();
        }

        @Test
        void noCatalogWithoutADatabaseToAsk() {
            when(context.getDataSource()).thenReturn(null);

            language.guarded(connection, SQL);

            assertThat(guardedCatalog("", "main").getName()).isEmpty();
        }

        @Test
        void theFunctionsOfTheSettingOrTheAggregates() {
            language.guarded(connection, SQL);
            verify(guards).create(anyString(), anyString(), any(),
                    eq(List.of("sum", "avg", "min", "max", "count", "concat")), any());

            when(context.getConfigValue(eq(SqlStatementLanguage.SQL_FUNCTIONS), any(), eq(String.class)))
                    .thenReturn(" trim , (?i)upper ,");
            language.guarded(connection, SQL);
            verify(guards).create(anyString(), anyString(), any(), eq(List.of("trim", "(?i)upper")), any());
        }
    }

    @Nested
    class HowAStatementRuns {

        @Test
        void theStatementOfTheGuardRunsAndItsRowsAreTheOneResult() throws Exception {
            when(guard.guard(SQL)).thenReturn("SELECT \"id\" FROM \"customer\"");
            Statement statement = mock(Statement.class);
            ResultSet rows = mock(ResultSet.class);
            java.sql.Connection running = mock(java.sql.Connection.class);
            // the first connection is asked for the current schema
            when(dataSource.getConnection()).thenReturn(jdbc, running);
            when(running.createStatement()).thenReturn(statement);
            when(statement.executeQuery("SELECT \"id\" FROM \"customer\"")).thenReturn(rows);

            List<ResultSet> results = language.execute(connection, SQL, Map.of());

            assertThat(results).hasSize(1);
            verify(jdbc).close();
            verify(running, never()).close();
            results.get(0).close();
            verify(rows).close();
            verify(statement).close();
            verify(running).close();
        }

        /** The vendor's code must not reach a caller that reads it as a number of Analysis Services. */
        @Test
        void aFailureOfTheDatabaseIsNoSqlExceptionAndGivesTheConnectionBack() throws Exception {
            Statement statement = mock(Statement.class);
            when(jdbc.createStatement()).thenReturn(statement);
            when(statement.executeQuery(anyString())).thenThrow(new SQLException("no such table", "42S02", 1146));

            assertThatThrownBy(() -> language.execute(connection, SQL, Map.of()))
                    .isInstanceOf(RuntimeException.class).hasMessageContaining("no such table");
            verify(statement).close();
        }

        @Test
        void aStatementTheGuardTurnsDownFailsWithItsReason() throws Exception {
            when(guard.guard(anyString())).thenThrow(new UnallowedStatementTypeGuardException("DELETE is not permitted"));

            assertThatThrownBy(() -> language.execute(connection, "delete from customer", Map.of()))
                    .isInstanceOf(FailedToParseQueryException.class).hasMessageContaining("DELETE is not permitted");
        }
    }

    @Test
    void theTimeoutHasASettingOfItsOwn() {
        assertThat(language.sqlTimeout()).isEqualTo(SqlStatementLanguage.SQL_TIMEOUT_DEFAULT);

        timeoutIs(90);
        assertThat(language.sqlTimeout()).isEqualTo(90);
        timeoutIs(" 0 ");
        assertThat(language.sqlTimeout()).isZero();

        timeoutIs("soon");
        assertThatThrownBy(language::sqlTimeout).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(SqlStatementLanguage.SQL_TIMEOUT);
        timeoutIs(-5);
        assertThatThrownBy(language::sqlTimeout).isInstanceOf(IllegalArgumentException.class);
    }

    private void timeoutIs(Object value) {
        when(context.getConfigValue(eq(SqlStatementLanguage.SQL_TIMEOUT), any(), eq(Object.class))).thenReturn(value);
    }
}
