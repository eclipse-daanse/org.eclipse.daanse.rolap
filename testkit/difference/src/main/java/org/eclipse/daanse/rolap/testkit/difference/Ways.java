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
package org.eclipse.daanse.rolap.testkit.difference;

import java.util.EnumMap;
import java.util.Map;

import org.eclipse.daanse.cwm.testkit.data.DataLayer;
import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.jdbc.datasource.testkit.api.DatabaseProvider;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;

/**
 * The ways one statement is run, which must all answer the same: each a context over the same FoodMart database with
 * caches of its own, and each execution on a connection of its own.
 */
public final class Ways implements AutoCloseable {

    /** One way of running a statement. */
    public enum Way {
        /** Native evaluation, the expression cache and the roll-up in memory off: the plainest the engine computes. */
        REFERENCE,
        /** The defaults, as a server runs. */
        STANDARD,
        /** The same text a second time on the standard context, over warm cells. */
        AGAIN,
        /** The standard context after every cell of every cube was forgotten. */
        COLD,
        /** The defaults plus the aggregate tables of the catalog. */
        AGGREGATES
    }

    private final DatabaseProvider provider;
    private final TestContext reference;
    private final TestContext standard;
    private final TestContext aggregates;

    private Ways(DatabaseProvider provider, TestContext reference, TestContext standard, TestContext aggregates) {
        this.provider = provider;
        this.reference = reference;
        this.standard = standard;
        this.aggregates = aggregates;
    }

    /**
     * FoodMart in an in-process database, a context for each way; {@code budgetMillis} bounds one execution. The
     * settings go into the standard context alone, so that the ways {@link Way#STANDARD}, {@link Way#AGAIN} and
     * {@link Way#COLD} check a switch against the reference: a switch that must not change an answer.
     */
    public static Ways overFoodMart(String database, long budgetMillis, Map<String, Object> standardSettings)
            throws Exception {
        DatabaseProvider provider = DatabaseProvider.byId(database);
        ActiveDatabase active = TestDatabases.activate(provider, "difference-foodmart");
        FoodmartTestInstance foodmart = new FoodmartTestInstance();
        var schema = foodmart.databaseSupplier().schema();
        DatabaseLayer.apply(active.dataSource(), active.dialect(), schema);
        DataLayer.apply(active.dataSource(), active.dialect(), schema, foodmart.dataSupplier());

        TestContext reference = context(active, foodmart, budgetMillis);
        for (String plain : new String[] { ConfigConstants.ENABLE_NATIVE_FILTER, ConfigConstants.ENABLE_NATIVE_CROSS_JOIN,
                ConfigConstants.ENABLE_NATIVE_NON_EMPTY, ConfigConstants.ENABLE_NATIVE_TOP_COUNT,
                ConfigConstants.ENABLE_EXP_CACHE, ConfigConstants.ENABLE_IN_MEMORY_ROLLUP }) {
            reference.putConfigValue(plain, false);
        }
        TestContext standard = context(active, foodmart, budgetMillis);
        standardSettings.forEach(standard::putConfigValue);
        TestContext aggregates = context(active, foodmart, budgetMillis);
        aggregates.putConfigValue(ConfigConstants.READ_AGGREGATES, true);
        aggregates.putConfigValue(ConfigConstants.USE_AGGREGATES, true);
        return new Ways(provider, reference, standard, aggregates);
    }

    private static TestContext context(ActiveDatabase active, FoodmartTestInstance foodmart, long budgetMillis) {
        TestContext context = new TestContext(active.dataSource(), active.dialect(), foodmart.mappingSupplier());
        context.putConfigValue(ConfigConstants.EXECUTE_DURATION, budgetMillis);
        return context;
    }

    /** The names statements may use, read through the reference context. */
    public Vocabulary vocabulary(int sample) {
        Connection connection = reference.getConnectionWithDefaultRole();
        try {
            return Vocabulary.of(connection, sample);
        } finally {
            connection.close();
        }
    }

    /** Runs the statement every way, in the order of {@link Way}. */
    public Map<Way, Outcome> runAll(String mdx) {
        Map<Way, Outcome> outcomes = new EnumMap<>(Way.class);
        outcomes.put(Way.REFERENCE, execute(reference, mdx));
        outcomes.put(Way.STANDARD, execute(standard, mdx));
        outcomes.put(Way.AGAIN, execute(standard, mdx));
        forgetEveryCell(standard);
        outcomes.put(Way.COLD, execute(standard, mdx));
        outcomes.put(Way.AGGREGATES, execute(aggregates, mdx));
        return outcomes;
    }

    /** Runs the statement one way, with what that way needs before it: a first run, or the cells forgotten. */
    public Outcome run(Way way, String mdx) {
        return switch (way) {
        case REFERENCE -> execute(reference, mdx);
        case STANDARD -> execute(standard, mdx);
        case AGAIN -> {
            execute(standard, mdx);
            yield execute(standard, mdx);
        }
        case COLD -> {
            forgetEveryCell(standard);
            yield execute(standard, mdx);
        }
        case AGGREGATES -> execute(aggregates, mdx);
        };
    }

    private static Outcome execute(TestContext context, String mdx) {
        Connection connection;
        try {
            connection = context.getConnectionWithDefaultRole();
        } catch (Throwable failed) {
            return Outcome.failed(failed);
        }
        try {
            Result result = connection.execute(connection.parseQuery(mdx));
            try {
                return Outcome.of(result);
            } finally {
                result.close();
            }
        } catch (Throwable failed) {
            return Outcome.failed(failed);
        } finally {
            try {
                connection.close();
            } catch (Throwable ignored) {
                // the outcome is what counts; a failing close shows in the next statement
            }
        }
    }

    private static void forgetEveryCell(TestContext context) {
        Connection connection = context.getConnectionWithDefaultRole();
        try {
            CacheControl cacheControl = connection.getCacheControl(null);
            for (Cube cube : connection.getCatalogReader().getCubes()) {
                cacheControl.flush(cacheControl.createMeasuresRegion(cube));
            }
        } finally {
            connection.close();
        }
    }

    @Override
    public void close() throws Exception {
        for (TestContext context : new TestContext[] { reference, standard, aggregates }) {
            try {
                context.deactivate(Map.of());
            } catch (Exception ignored) {
                // closing the others matters more
            }
        }
        provider.close();
    }
}
