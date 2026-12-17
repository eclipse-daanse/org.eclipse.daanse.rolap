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
 *   SmartCity Jena, Stefan Bischof - initial
 */
package org.eclipse.daanse.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.query.component.Query;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.DrillThroughRows;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapConfig;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A query handed to the connection directly keeps the time rule of a statement a caller sent: the smaller of the
 * context's {@code executeDuration} and the statement's time, {@code queryTimeout} -- the same limit as through
 * Statement.executeQuery.
 */
class AQueryHandedToTheConnectionKeepsTheSharedTimeRuleTest {

    static final String CROSS = "select NON EMPTY CrossJoin([Customers].[Name].Members, [Product].[Product Name].Members)"
            + " on 0 from [Sales]";

    @Test
    @RolapContextTest(FoodmartTestInstance.class)
    @RolapConfig(key = ConfigConstants.EXECUTE_DURATION, value = "1", type = Long.class)
    void theExecuteDurationHoldsBelowTheQueryTimeout(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Query query = connection.parseQuery(CROSS);
        assertThatThrownBy(() -> connection.execute(query)).as("one millisecond, not the twenty seconds")
                .hasStackTraceContaining("Query timeout of 0.001 seconds reached");
    }

    /**
     * The rows behind a cell keep the statement's time as well: a drill-through whose SQL starts after the statement's
     * one second has passed is cut, though the context's {@code executeDuration} sets no limit.
     */
    @Test
    @RolapContextTest(FoodmartTestInstance.class)
    @RolapConfig(key = ConfigConstants.QUERY_TIMEOUT, value = "1", type = Integer.class)
    void theRowsBehindACellKeepTheStatementsTime(Context<?> context) {
        Cell cell = aCellOfTheSmallQuery(context);
        RolapUtil.setHook(context, sql -> pause(1500));
        try {
            assertThatThrownBy(() -> firstRowBehind(cell)).as("one second of the statement, not the unlimited context")
                    .hasStackTraceContaining("Query timeout");
        } finally {
            RolapUtil.setHook(context, null);
        }
    }

    /** Within the statement's time, the same slow drill-through reads its rows. */
    @Test
    @RolapContextTest(FoodmartTestInstance.class)
    void withinTheStatementsTimeTheRowsBehindACellAreRead(Context<?> context) throws Exception {
        Cell cell = aCellOfTheSmallQuery(context);
        RolapUtil.setHook(context, sql -> pause(1500));
        try {
            assertThat(firstRowBehind(cell)).as("a row behind the cell").isTrue();
        } finally {
            RolapUtil.setHook(context, null);
        }
    }

    /** Without any time set, neither by the statement nor by the context, the slow drill-through is not cut. */
    @Test
    @RolapContextTest(FoodmartTestInstance.class)
    @RolapConfig(key = ConfigConstants.QUERY_TIMEOUT, value = "0", type = Integer.class)
    void withoutAnyTimeTheRowsBehindACellAreRead(Context<?> context) throws Exception {
        Cell cell = aCellOfTheSmallQuery(context);
        RolapUtil.setHook(context, sql -> pause(1500));
        try {
            assertThat(firstRowBehind(cell)).as("no limit at all").isTrue();
        } finally {
            RolapUtil.setHook(context, null);
        }
    }

    private static Cell aCellOfTheSmallQuery(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Query query = connection.parseQuery(
                "select {[Measures].[Unit Sales]} on 0 from [Sales] where [Time].[1997].[Q1].[1]");
        return connection.execute(query).getCell(new int[] { 0 });
    }

    private static boolean firstRowBehind(Cell cell) throws Exception {
        try (DrillThroughRows rows = cell.drillThroughInternal(5, 0, List.of(), false, null)) {
            return rows.next();
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @RolapContextTest(FoodmartTestInstance.class)
    void withinTheLimitsTheSmallQueryAnswers(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Query query = connection.parseQuery("select {[Measures].[Unit Sales]} on 0 from [Sales]");
        assertThat(connection.execute(query).getCell(new int[] { 0 }).getValue()).isEqualTo(266773.0);
    }
}
