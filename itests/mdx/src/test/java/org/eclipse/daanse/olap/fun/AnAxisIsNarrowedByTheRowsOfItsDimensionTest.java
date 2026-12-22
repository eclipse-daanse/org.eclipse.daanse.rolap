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

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Auto-exists as Analysis Services does it, over FoodMart's two hierarchies of Time that both read time_by_day: an
 * axis or a named set under a member of the other hierarchy in the slicer or the subcube shows the members that
 * share rows with it (twelve months under a year of the other hierarchy, the quarter of a week). Counted from time_by_day: week 20 of 1997 lies in May, so in Q2 alone; the
 * months of 1997 are twelve of the twenty-four the level holds.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnAxisIsNarrowedByTheRowsOfItsDimensionTest {

    private static Result run(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> rowNames(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.get(0).getName()).toList();
    }

    @Test
    void theMonthsUnderAYearOfTheWeeklyHierarchyAreTheYears(Context<?> context) {
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0, [Time].[Time].[Month].Members ON 1"
                + " FROM [Sales] WHERE [Time].[Weekly].[1997]");
        assertEquals(12, result.getAxes()[1].getPositions().size());
        for (Position position : result.getAxes()[1].getPositions()) {
            assertEquals("1997", position.get(0).getParentMember().getParentMember().getName());
        }
    }

    @Test
    void theChildrenOfAYearUnderAWeekAreTheQuartersOfTheWeek(Context<?> context) {
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0, [Time].[Time].[1997].Children ON 1"
                + " FROM [Sales] WHERE [Time].[Weekly].[1997].[20]");
        assertEquals(List.of("Q2"), rowNames(result));
    }

    /** Deep, not shallow: the tail of the narrowed months is the one month of the week, not the last three of all. */
    @Test
    void tailSeesTheNarrowedSet(Context<?> context) {
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0, Tail([Time].[Time].[Month].Members, 3) ON 1"
                + " FROM [Sales] WHERE [Time].[Weekly].[1997].[20]");
        assertEquals(1, result.getAxes()[1].getPositions().size());
        assertEquals("Q2", result.getAxes()[1].getPositions().get(0).get(0).getParentMember().getName());
    }

    @Test
    void aNamedSetIsNarrowedAndAFormulaCountsTheWholeLevel(Context<?> context) {
        Result result = run(context, "WITH SET S AS [Time].[Time].[Quarter].Members"
                + " MEMBER [Measures].[InSet] AS Count(S) MEMBER [Measures].[InFormula] AS Count([Time].[Time].[Quarter].Members)"
                + " SELECT {[Measures].[InSet], [Measures].[InFormula]} ON 0 FROM [Sales] WHERE [Time].[Weekly].[1997].[20]");
        assertEquals(1, ((Number) result.getCell(new int[] { 0 }).getValue()).intValue());
        assertEquals(8, ((Number) result.getCell(new int[] { 1 }).getValue()).intValue());
    }


    @Test
    void aSubselectNarrowsLikeTheSlicer(Context<?> context) {
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0, [Time].[Time].[1997].Children ON 1"
                + " FROM (SELECT {[Time].[Weekly].[1997].[20]} ON 0 FROM [Sales])");
        assertEquals(List.of("Q2"), rowNames(result));
    }

    /** With the switch off the level stays whole, as Mondrian read it. */
    @Test
    void withTheSwitchOffTheLevelStaysWhole(Context<?> context) {
        AbstractBasicContext<?> basic = (AbstractBasicContext<?>) context;
        basic.putConfigValue(ConfigConstants.AUTO_EXISTS, false);
        try {
            Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0, [Time].[Time].[Month].Members ON 1"
                    + " FROM [Sales] WHERE [Time].[Weekly].[1997]");
            assertEquals(24, result.getAxes()[1].getPositions().size());
        } finally {
            basic.removeConfigValue(ConfigConstants.AUTO_EXISTS);
        }
    }
}
