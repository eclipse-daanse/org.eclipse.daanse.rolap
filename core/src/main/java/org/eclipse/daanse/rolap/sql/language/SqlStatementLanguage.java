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

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.eclipse.daanse.olap.api.ContextConfig;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.db.DatabaseSchema;
import org.eclipse.daanse.olap.api.query.StatementLanguage;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.exceptions.FailedToParseQueryException;
import org.eclipse.daanse.sql.guard.api.SqlGuard;
import org.eclipse.daanse.sql.guard.api.SqlGuardFactory;
import org.eclipse.daanse.sql.guard.api.exception.GuardException;
import org.eclipse.daanse.sql.guard.api.exception.UnparsableStatementGuardException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SQL as a language of a relational context: a statement passes the context's SQL guard, over the tables the role of
 * its connection may read, and runs on the context's data source. A context without a guard speaks no SQL.
 */
public final class SqlStatementLanguage implements StatementLanguage {

    /** The setting that names the functions a SQL statement may call. */
    public static final String SQL_FUNCTIONS = "sqlGuardFunctions";

    /** The functions a SQL statement may call unless {@value #SQL_FUNCTIONS} names others. */
    public static final String SQL_FUNCTIONS_DEFAULT = "sum,avg,min,max,count,concat";

    /** The setting with the seconds a SQL statement may run; it is apart from the query timeout of MDX. */
    public static final String SQL_TIMEOUT = "sqlQueryTimeout";

    /** The seconds a SQL statement may run unless {@value #SQL_TIMEOUT} says otherwise. */
    public static final int SQL_TIMEOUT_DEFAULT = 20;

    private static final Logger LOGGER = LoggerFactory.getLogger(SqlStatementLanguage.class);

    private final RelationalContext<?> context;

    public SqlStatementLanguage(RelationalContext<?> context) {
        this.context = context;
    }

    /**
     * Whether the text is SQL. Its words decide; a rare MDX statement whose words look like SQL is MDX where the MDX
     * parser reads it and the guard cannot.
     */
    @Override
    public boolean accepts(String statement) {
        SqlGuardFactory guards = context.getSqlGuardFactory().orElse(null);
        return guards != null && SqlText.readsAsSql(statement)
                && !(parsesAsMdx(statement) && !parsesAsSql(guards, statement));
    }

    private boolean parsesAsMdx(String statement) {
        try {
            context.getMdxParserProvider().newParser(statement, context.getFunctionService().getPropertyWords())
                    .parseMdxStatement();
            return true;
        } catch (Exception noMdx) {
            return false;
        }
    }

    /** Asked over no tables: a guard that can read the text refuses it for another reason than its syntax. */
    private boolean parsesAsSql(SqlGuardFactory guards, String statement) {
        try {
            guards.create("", "", new GuardDatabaseCatalog("", "", List.of()), List.of(), context.getDialect())
                    .guard(statement);
            return true;
        } catch (UnparsableStatementGuardException noSql) {
            return false;
        } catch (GuardException refused) {
            return true;
        }
    }

    /**
     * Runs the statement, its one result set the rows.
     *
     * @throws FailedToParseQueryException when the guard refuses the statement
     */
    @Override
    public List<ResultSet> execute(Connection connection, String statement, Map<String, String> properties) {
        // a failure of the database is thrown unchecked: the caller would read the vendor code of a SQLException as a
        // number of Analysis Services
        return List.of(guarded(connection, statement).execute());
    }

    /**
     * The statement as the guard lets it through under the role of the connection, not run yet.
     *
     * @throws FailedToParseQueryException when the guard refuses the statement
     */
    public GuardedSqlQuery guarded(Connection connection, String statement) {
        SqlGuardFactory guards = context.getSqlGuardFactory().orElseThrow(
                () -> new IllegalStateException("The catalog " + context.getName() + " has no SQL guard"));
        List<DatabaseSchema> schemas = List.copyOf(connection.getCatalogReader().getDatabaseSchemas());
        Place place = place(schemas);
        SqlGuard guard = guards.create(place.catalog(), place.schema(),
                new GuardDatabaseCatalog(place.catalog(), place.schema(), schemas), sqlFunctions(),
                context.getDialect());
        try {
            ContextConfig config = context.getConfig();
            return new GuardedSqlQuery(guard.guard(statement), context.getDataSource(), sqlTimeout(),
                    config == null ? 0 : config.resultLimit());
        } catch (GuardException refused) {
            throw new FailedToParseQueryException(statement, refused);
        }
    }

    /**
     * Where an unqualified table name is looked up: the database's catalog, not the OLAP catalog, whose name may hold
     * a dot the guard reads as a qualifier, and the schema a connection to the database is in.
     */
    private record Place(String catalog, String schema) {
    }

    /**
     * The catalog and the schema a database connection is in ({@code main} on DuckDB, {@code public} on PostgreSQL).
     * When the driver does not say the schema and the catalog has exactly one, that one; otherwise the empty string,
     * which resolves nothing and lets the guard report the name as unknown.
     */
    private Place place(List<DatabaseSchema> schemas) {
        String catalog = null;
        String schema = null;
        DataSource dataSource = context.getDataSource();
        if (dataSource != null) {
            try (var connection = dataSource.getConnection()) {
                schema = connection.getSchema();
                catalog = connection.getCatalog();
            } catch (SQLException e) {
                LOGGER.debug("default schema of catalog {} not readable", context.getName(), e);
            }
        }
        if (schema == null || schema.isBlank()) {
            schema = schemas.size() == 1 && schemas.get(0).getName() != null ? schemas.get(0).getName() : "";
        }
        return new Place(catalog == null ? "" : catalog, schema);
    }

    /**
     * The functions a SQL statement may call, as the guard's whitelist: the setting {@value #SQL_FUNCTIONS} of the
     * context, a comma separated list of full-match patterns; by default the aggregates and {@code concat}. An empty
     * setting allows no function.
     */
    private List<String> sqlFunctions() {
        String configured = context.getConfigValue(SQL_FUNCTIONS, SQL_FUNCTIONS_DEFAULT, String.class);
        if (configured == null) {
            configured = SQL_FUNCTIONS_DEFAULT;
        }
        return Arrays.stream(configured.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * The seconds a SQL statement may run: the setting {@value #SQL_TIMEOUT} of the context, a whole number or its
     * text, by default {@value #SQL_TIMEOUT_DEFAULT}; 0 means no limit.
     *
     * @throws IllegalArgumentException if the setting is no whole number of seconds or is negative
     */
    int sqlTimeout() {
        Object configured = context.getConfigValue(SQL_TIMEOUT, null, Object.class);
        if (configured == null) {
            return SQL_TIMEOUT_DEFAULT;
        }
        long seconds;
        if (configured instanceof Integer || configured instanceof Long || configured instanceof Short) {
            seconds = ((Number) configured).longValue();
        } else if (configured instanceof String text) {
            try {
                seconds = Long.parseLong(text.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "The setting " + SQL_TIMEOUT + " is no whole number of seconds: " + configured, e);
            }
        } else {
            throw new IllegalArgumentException(
                    "The setting " + SQL_TIMEOUT + " is no whole number of seconds: " + configured);
        }
        if (seconds < 0 || seconds > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "The setting " + SQL_TIMEOUT + " is no whole number of seconds: " + configured);
        }
        return (int) seconds;
    }
}
