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
package org.eclipse.daanse.olap.fun;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Tuple existence in the formula of a cell, over FoodMart's two hierarchies of Time that both read time_by_day
 * (Analysis Services: a crossjoin of two hierarchies of one dimension in a formula counts the
 * pairs a row carries, a tuple written out that no row carries falls). Counted from time_by_day for 1997: 57 of the
 * 4 x 52 quarter-week pairs share a day; week 40 lies in Q3 alone.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ATupleOfSistersInAFormulaStandsInARowTest {

    private static final String PAIRS = "CrossJoin([Time].[Time].[1997].Children, [Time].[Weekly].[1997].Children)";
    private static final String WRITTEN_OUT = "{([Time].[Time].[1997].[Q1], [Time].[Weekly].[1997].[40]),"
            + " ([Time].[Time].[1997].[Q3], [Time].[Weekly].[1997].[40])}";

    private static int count(Context<?> context, String set) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(
                "WITH MEMBER [Measures].[N] AS Count(" + set + ") SELECT {[Measures].[N]} ON 0 FROM [Sales]"));
        return ((Number) result.getCell(new int[] { 0 }).getValue()).intValue();
    }

    @Test
    void aCrossJoinOfTheQuartersAndTheWeeksInAFormulaCountsThePairsThatShareADay(Context<?> context) {
        assertEquals(57, count(context, PAIRS));
    }

    @Test
    void aQuarterAndAWeekWrittenOutWithoutACommonDayFallFromTheSet(Context<?> context) {
        assertEquals(1, count(context, WRITTEN_OUT));
    }

    /** With the switch off every pair and every tuple written out stays, as Mondrian counts them. */
    @Test
    void withTheSwitchOffEveryPairStays(Context<?> context) {
        AbstractBasicContext<?> basic = (AbstractBasicContext<?>) context;
        basic.putConfigValue(ConfigConstants.AUTO_EXISTS, false);
        try {
            assertEquals(208, count(context, PAIRS));
            assertEquals(2, count(context, WRITTEN_OUT));
        } finally {
            basic.removeConfigValue(ConfigConstants.AUTO_EXISTS);
        }
    }
}
