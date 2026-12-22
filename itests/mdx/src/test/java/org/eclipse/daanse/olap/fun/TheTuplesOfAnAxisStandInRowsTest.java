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
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Auto-exists on the tuples themselves, over FoodMart's two hierarchies of Time that both read time_by_day
 * (as Analysis Services: a crossjoin of two hierarchies of one dimension holds the pairs a row carries, an explicit
 * member that shares no row with the slicer falls, the formula of a cell counts the whole level). Counted from time_by_day for 1997: a quarter shares days with fourteen weeks (Q4 with fifteen, the
 * last days of December lie in weeks 1 to 3), 57 pairs of the 4 x 52; week 40 lies in Q3 alone.
 */
@RolapContextTest(FoodmartTestInstance.class)
class TheTuplesOfAnAxisStandInRowsTest {

    private static Result run(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> rowNames(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.get(0).getName()).toList();
    }

    private static Set<String> pairs(String quarter, int... weeks) {
        Set<String> pairs = new TreeSet<>();
        for (int week : weeks) {
            pairs.add(quarter + "/" + week);
        }
        return pairs;
    }

    @Test
    void aCrossJoinOfTheQuartersAndTheWeeksHoldsThePairsThatShareADay(Context<?> context) {
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0,"
                + " CrossJoin([Time].[Time].[1997].Children, [Time].[Weekly].[1997].Children) ON 1 FROM [Sales]");
        Set<String> expected = new TreeSet<>();
        expected.addAll(pairs("Q1", 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15));
        expected.addAll(pairs("Q2", 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28));
        expected.addAll(pairs("Q3", 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41));
        expected.addAll(pairs("Q4", 1, 2, 3, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52));
        Set<String> actual = new TreeSet<>();
        for (Position position : result.getAxes()[1].getPositions()) {
            actual.add(position.get(0).getName() + "/" + position.get(1).getName());
        }
        assertEquals(expected, actual);
        assertEquals(57, result.getAxes()[1].getPositions().size());
    }

    @Test
    void anExplicitQuarterThatSharesNoDayWithTheWeekInTheSlicerFalls(Context<?> context) {
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON 0,"
                + " {[Time].[Time].[1997].[Q1], [Time].[Time].[1997].[Q3]} ON 1 FROM [Sales] WHERE [Time].[Weekly].[1997].[40]");
        assertEquals(List.of("Q3"), rowNames(result));
    }

    @Test
    void aNamedSetOfExplicitMembersIsNarrowedLikeAnAxis(Context<?> context) {
        Result result = run(context, "WITH SET S AS {[Time].[Time].[1997].[Q1], [Time].[Time].[1997].[Q3]}"
                + " MEMBER [Measures].[N] AS Count(S) SELECT {[Measures].[N]} ON 0 FROM [Sales] WHERE [Time].[Weekly].[1997].[40]");
        assertEquals(1, ((Number) result.getCell(new int[] { 0 }).getValue()).intValue());
    }

    /** The formula counts the whole level in every cell, also while the axis is sorted by it. */
    @Test
    void aFormulaTheAxisIsSortedByCountsTheWholeLevel(Context<?> context) {
        Result result = run(context, "WITH MEMBER [Measures].[C] AS Count([Time].[Time].[Quarter].Members)"
                + " SELECT {[Measures].[C]} ON 0, Order([Store].[Store].[Store Country].Members, [Measures].[C], BDESC) ON 1"
                + " FROM [Sales] WHERE [Time].[Weekly].[1997].[20]");
        assertEquals(3, result.getAxes()[1].getPositions().size());
        for (int row = 0; row < 3; row++) {
            assertEquals(8, ((Number) result.getCell(new int[] { 0, row }).getValue()).intValue());
        }
    }
}
