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
package org.eclipse.daanse.olap.fun;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * EXISTING and Exists over two hierarchies of one dimension keep what shares rows of the dimension table, as
 * Analysis Services answers: [Time].[Time] and [Time].[Weekly] both read time_by_day, and the weeks of 1997 with a day in its
 * first quarter are weeks 2 to 15 -- 14 of 52 (counted from the FoodMart rows of time_by_day).
 */
@RolapContextTest(FoodmartTestInstance.class)
class ExistingOverHierarchiesOfOneDimensionTest {

    private static Object cell(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getCell(new int[] { 0 }).getValue();
    }

    @Test
    void existingKeepsTheWeeksWithADayInTheQuarterOfTheSlicer(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        String counts = "WITH MEMBER [Measures].[N] AS 'Count(EXISTING [Time].[Weekly].[1997].Children)' "
                + "MEMBER [Measures].[All] AS 'Count([Time].[Weekly].[1997].Children)' ";
        assertEquals(14, ((Number) cell(connection, counts + "SELECT {[Measures].[N]} ON 0 FROM [Sales] WHERE [Time].[Time].[1997].[Q1]")).intValue());
        assertEquals(52, ((Number) cell(connection, counts + "SELECT {[Measures].[All]} ON 0 FROM [Sales] WHERE [Time].[Time].[1997].[Q1]")).intValue());
    }

    @Test
    void existsKeepsTheWeeksThatShareRowsWithTheQuarter(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("SELECT {[Measures].[Unit Sales]} ON 0, "
                + "Exists([Time].[Weekly].[1997].Children, {[Time].[Time].[1997].[Q1]}) ON 1 FROM [Sales]"));
        assertEquals(14, result.getAxes()[1].getPositions().size());
        assertEquals("2", result.getAxes()[1].getPositions().get(0).get(0).getName());
    }

}
