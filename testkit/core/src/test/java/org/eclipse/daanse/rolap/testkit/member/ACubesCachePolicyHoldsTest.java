/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.testkit.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.eclipse.daanse.rolap.testkit.core.FixtureSql;
import java.lang.reflect.Method;
import java.sql.Statement;

/**
 * What a cube keeps holds in ROLAP as in the provider ({@code CubeCachePolicies}): a cube tagged
 * {@code daanse:cache.cells=off} reads its cells again, one tagged {@code daanse:cache.members=off} reads its members
 * again where no other cube keeps them -- what the member readers did, lost with the ROLAP element tree. A member
 * flush reads the dimension table again: the loader forgot, and the rows the SQL family kept below it are forgotten too.
 *
 * <pre>
 * DIM A, B, C (shared by CubeA over FACT_A and CubeB over FACT_B, each 1+2+3 = 6)
 * </pre>
 */
class ACubesCachePolicyHoldsTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static final String VALUE = "SELECT {[Measures].[Val]} ON 0 FROM [%s]";
    private static final String KEYS = "SELECT [SharedDim].[KeyHierarchy].[KeyLevel].Members ON 0 FROM [%s]";

    /** The SELECTs the engine sends, counted at the data source. */
    private static DataSource counting(DataSource behind, AtomicInteger selects) {
        return (DataSource) Proxy.newProxyInstance(DataSource.class.getClassLoader(), new Class<?>[] { DataSource.class },
                forward(behind, (method, result) -> method.getName().equals("getConnection")
                        ? connection((java.sql.Connection) result, selects) : result));
    }

    private static java.sql.Connection connection(java.sql.Connection behind, AtomicInteger selects) {
        return (java.sql.Connection) Proxy.newProxyInstance(java.sql.Connection.class.getClassLoader(),
                new Class<?>[] { java.sql.Connection.class }, forward(behind, (method, result) -> {
                    if (result instanceof PreparedStatement prepared) {
                        return statement(prepared, PreparedStatement.class, selects);
                    }
                    if (result instanceof Statement plain) {
                        return statement(plain, Statement.class, selects);
                    }
                    return result;
                }));
    }

    private static Object statement(Statement behind, Class<?> type, AtomicInteger selects) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
            if (method.getName().startsWith("execute")) {
                selects.incrementAndGet();
            }
            try {
                return method.invoke(behind, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private interface After {
        Object apply(Method method, Object result) throws Throwable;
    }

    private static InvocationHandler forward(Object behind, After after) {
        return (proxy, method, args) -> {
            try {
                return after.apply(method, method.invoke(behind, args));
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        };
    }

    /** A catalog over its own database, the data source counting what the engine sends. */
    private record Shop(TestContext context, Connection connection, ActiveDatabase db, AtomicInteger selects)
            implements AutoCloseable {

        static Shop of(String name, SharedOrdinalCatalogSupplier supplier) throws Exception {
            ActiveDatabase db = DATABASES.activate(name);
            DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
            SharedOrdinalCatalogSupplier.insertRows(db.dataSource());
            AtomicInteger selects = new AtomicInteger();
            TestContext context = new TestContext(counting(db.dataSource(), selects), db.dialect(), supplier);
            return new Shop(context, ((Context<?>) context).getConnectionWithDefaultRole(), db, selects);
        }

        /** How many statements the query sends. */
        int sends(String mdx) {
            int before = selects.get();
            connection.execute(connection.parseQuery(mdx)).close();
            return selects.get() - before;
        }

        Cube cube(String name) {
            return connection.getCatalog().lookupCube(name).orElseThrow();
        }

        @Override
        public void close() throws Exception {
            context.deactivate(Map.of());
        }
    }

    @Test
    void aCubeThatKeepsNoCellsReadsThemAgainAndTheOtherDoesNot() throws Exception {
        try (Shop shop = Shop.of("CachePolicyCells", new SharedOrdinalCatalogSupplier(null, null, false, null, "off"))) {
            assertThat(Star.of(shop.cube(SharedOrdinalCatalogSupplier.CUBE_A)).cachePolicy().cells()).isFalse();
            assertThat(Star.of(shop.cube(SharedOrdinalCatalogSupplier.CUBE_B)).cachePolicy().cells()).isTrue();

            shop.sends(VALUE.formatted(SharedOrdinalCatalogSupplier.CUBE_A));
            shop.sends(VALUE.formatted(SharedOrdinalCatalogSupplier.CUBE_B));

            assertThat(shop.sends(VALUE.formatted(SharedOrdinalCatalogSupplier.CUBE_A))).as("CubeA reads again")
                    .isPositive();
            assertThat(shop.sends(VALUE.formatted(SharedOrdinalCatalogSupplier.CUBE_B))).as("CubeB answers kept")
                    .isZero();
        }
    }

    @Test
    void aCubeThatKeepsNoMembersReadsThemAgainWhereNoOtherCubeKeepsThem() throws Exception {
        try (Shop shop = Shop.of("CachePolicyMembersNone", new SharedOrdinalCatalogSupplier("off", "off", false))) {
            assertThat(Star.of(shop.cube(SharedOrdinalCatalogSupplier.CUBE_A)).cachePolicy().members()).isFalse();
            shop.sends(KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_A));

            assertThat(shop.sends(KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_A))).as("the members are read again")
                    .isPositive();
        }
        // CubeB keeps the shared hierarchy's members: the rows stay below, CubeA's loader places them again
        try (Shop shop = Shop.of("CachePolicyMembersShared", new SharedOrdinalCatalogSupplier("off", null, false))) {
            shop.sends(KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_A));

            assertThat(shop.sends(KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_A))).isZero();
        }
    }

    @Test
    void aMemberFlushReadsTheDimensionTableAgain() throws Exception {
        try (Shop shop = Shop.of("CachePolicyFlush", new SharedOrdinalCatalogSupplier())) {
            String keys = KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_A);
            assertThat(names(shop.connection, keys)).containsExactly("C", "B", "A");
            assertThat(names(shop.connection, KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_B)))
                    .containsExactly("C", "B", "A");
            try (java.sql.Connection jdbc = shop.db.dataSource().getConnection();
                    PreparedStatement insert = jdbc
                            .prepareStatement(FixtureSql.quoted(jdbc, "insert into \"DIM\" (\"KEY\", \"ORD\") values ('D', 0)"))) {
                insert.executeUpdate();
            }

            Hierarchy hierarchy = shop.cube(SharedOrdinalCatalogSupplier.CUBE_A).getHierarchies().stream()
                    .filter(h -> h.getName().equals("KeyHierarchy")).findFirst().orElseThrow();
            CacheControl cacheControl = shop.connection.getCacheControl(null);
            cacheControl.flush(cacheControl.createMemberSet(hierarchy.getAllMember(), true));

            assertThat(names(shop.connection, keys)).containsExactly("D", "C", "B", "A");
            // CubeB uses the same hierarchy: the flush reached its members too
            assertThat(names(shop.connection, KEYS.formatted(SharedOrdinalCatalogSupplier.CUBE_B)))
                    .containsExactly("D", "C", "B", "A");
        }
    }

    private static List<String> names(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        try {
            return result.getAxes()[0].getPositions().stream().map((Position p) -> p.get(0).getName()).toList();
        } finally {
            result.close();
        }
    }
}
