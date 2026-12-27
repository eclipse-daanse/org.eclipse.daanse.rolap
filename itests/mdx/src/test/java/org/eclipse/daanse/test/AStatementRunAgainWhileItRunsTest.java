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
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.daanse.rolap.testkit.assertions.FlushSchemaCacheModifier.flushSchemaCache;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.execution.Statement;
import org.eclipse.daanse.olap.api.result.CellSet;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A statement run a second time while its first execution still reads: the second ends the first one's execution and
 * runs (MONDRIAN-1014), and the first still returns its own result, as the provider does. The first failed at its own
 * end before ("CellSetImpl@.. != null": the statement had ended it already, 2).
 */
@RolapContextTest(FoodmartTestInstance.class)
class AStatementRunAgainWhileItRunsTest {

    private static final String SALES = "select {[Measures].[Unit Sales]} on 0, {[Gender].[Gender].Members} on 1 from [Sales]";
    private static final String WAREHOUSE = "select {[Measures].[Warehouse Sales]} on 0 from [Warehouse]";

    @Test
    void theFirstExecutionStillReturnsItsOwnResult(Context<?> context) throws Exception {
        Connection connection = context.getConnectionWithDefaultRole();
        flushSchemaCache(connection);
        Statement statement = connection.createStatement();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // holds the first execution's cell read (it runs on a loader thread) until the second has run; the second reads
        // another cube's facts, so it waits for no segment of the first
        RolapUtil.setHook(context, sql -> {
            if (sql.contains("sales_fact_1997") && held.getCount() > 0) {
                held.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<CellSet> first = executor.submit(() -> statement.executeQuery(SALES));
            assertThat(held.await(30, TimeUnit.SECONDS)).as("the first execution reads its cells").isTrue();
            ExecutionImpl displaced = (ExecutionImpl) statement.getCurrentExecution();

            CellSet second = statement.executeQuery(WAREHOUSE);
            // let go, not ended: ending it swept its segment load and the held SQL was cancelled ("Failed to load
            // segment ... INTERRUPT") -- depending on when the cancel came, red or green
            assertThat(displaced.isDone()).as("the first execution still runs").isFalse();
            release.countDown();

            assertThat(second).isNotNull();
            assertThat(first.get(60, TimeUnit.SECONDS)).isNotNull().isNotSameAs(second);
        } finally {
            release.countDown();
            RolapUtil.setHook(context, null);
            executor.shutdownNow();
        }
    }
}
