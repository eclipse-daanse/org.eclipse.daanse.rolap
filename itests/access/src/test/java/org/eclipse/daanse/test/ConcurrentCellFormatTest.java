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
import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Cells of a measure without a format string, formatted on several threads at
 * once. Every thread reads its own result; the formatted text must match the
 * cell's own value. TinySales' Unit Sales has no format string, so its cells go
 * through the format for the empty format string, one instance shared by every
 * caller in the JVM.
 */
class ConcurrentCellFormatTest {

    private static final int THREADS = 8;
    private static final int ROUNDS = 2_000;

    private static final String MDX = """
            select {[Measures].[Unit Sales]} on 0,
              NonEmptyCrossJoin([Store2].[Store State].MEMBERS, [Product].[Product Family].MEMBERS) on 1
            from [TinySales]
            """;

    private static final double[] VALUES = { 7_102, 53_656, 13_990, 6_106, 48_537, 13_016 };
    private static final String[] TEXTS = { "7,102", "53,656", "13,990", "6,106", "48,537", "13,016" };

    @Test
    @RolapContextTest(value = AccessControlRollupInstances.WithNativePartialNoDefaultHasAll.class)
    void cellsFormattedConcurrentlyKeepTheirOwnText(Context<?> context) throws Exception {
        Queue<String> wrongValues = new ConcurrentLinkedQueue<>();
        Queue<String> wrongTexts = new ConcurrentLinkedQueue<>();
        CyclicBarrier start = new CyclicBarrier(THREADS);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                futures.add(pool.submit(() -> {
                    Connection connection = context.getConnection(new ConnectionProps(List.of("test")));
                    try {
                        Result result = executeQuery(connection, MDX);
                        List<Cell> cells = new ArrayList<>();
                        for (int row = 0; row < VALUES.length; row++) {
                            Cell cell = result.getCell(new int[] { 0, row });
                            cells.add(cell);
                            double value = ((Number) cell.getValue()).doubleValue();
                            if (value != VALUES[row]) {
                                wrongValues.add("row " + row + ": " + value);
                            }
                        }
                        start.await(1, TimeUnit.MINUTES);
                        for (int round = 0; round < ROUNDS; round++) {
                            int row = round % VALUES.length;
                            String text = cells.get(row).getFormattedValue();
                            if (!TEXTS[row].equals(text) && wrongTexts.size() < 20) {
                                wrongTexts.add(TEXTS[row] + " formatted as '" + text + "'");
                            }
                        }
                    } finally {
                        connection.close();
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.MINUTES);
            }
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(1, TimeUnit.MINUTES);
        }
        assertThat(wrongValues).as("cell values read on concurrent connections").isEmpty();
        assertThat(wrongTexts).as("cells formatted concurrently, each against its own value").isEmpty();
    }
}
