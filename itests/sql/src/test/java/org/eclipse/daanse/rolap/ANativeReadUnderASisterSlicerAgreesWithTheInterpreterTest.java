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
package org.eclipse.daanse.rolap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapConfig;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Auto-exists under the native reads: a set read natively under a member of the other hierarchy of its dimension
 * answers as the interpreter does (as Analysis Services: the quarter of a week; a named set over the slicer's own
 * hierarchy is the slicer member). A sister member over the same rows is written onto the
 * table as the context is, and under NON EMPTY the facts agree with the rows: week 20 of 1997 lies in May. A member
 * of the argument's own hierarchy in the slicer makes the native read decline, as it would read the level whole.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ANativeReadUnderASisterSlicerAgreesWithTheInterpreterTest {

    private static final String MONTHS_OF_THE_WEEK = "SELECT {[Measures].[Unit Sales]} ON 0, NON EMPTY CrossJoin("
            + "[Product].[Product].[Product Family].Members, [Time].[Time].[Month].Members) ON 1 FROM [Sales]"
            + " WHERE [Time].[Weekly].[1997].[20]";

    private static final String COUNTRIES_IN_A_NAMED_SET = "WITH SET [s] AS [Store].[Store].[Store Country].Members"
            + " SET [ne] AS NonEmptyCrossJoin([Product].[Product].[Product Family].Members, [s])"
            + " SELECT Generate([ne], {[Product].[Product].CurrentMember}) ON 0 FROM [Sales] WHERE [Store].[Store].[Mexico]";

    private static Result run(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> monthsOf(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.get(1).getName()).toList();
    }

    @Test
    @RolapConfig(key = ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, value = "true", type = Boolean.class)
    void theMonthsOfAWeekUnderANativeCrossJoin(Context<?> context) {
        Result result = run(context, MONTHS_OF_THE_WEEK);
        assertEquals(List.of("5", "5", "5"), monthsOf(result));
    }

    @Test
    @RolapConfig(key = ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, value = "false", type = Boolean.class)
    void theMonthsOfAWeekUnderTheInterpreter(Context<?> context) {
        Result result = run(context, MONTHS_OF_THE_WEEK);
        assertEquals(List.of("5", "5", "5"), monthsOf(result));
    }

    @Test
    @RolapConfig(key = ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, value = "true", type = Boolean.class)
    void aNamedSetOverTheSlicersOwnHierarchyIsTheSlicerMemberNatively(Context<?> context) {
        Result result = run(context, COUNTRIES_IN_A_NAMED_SET);
        List<Position> positions = result.getAxes()[0].getPositions();
        assertEquals(List.of(), positions.stream().map(p -> p.get(0).getName()).toList());
    }

    @Test
    @RolapConfig(key = ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, value = "false", type = Boolean.class)
    void aNamedSetOverTheSlicersOwnHierarchyIsTheSlicerMemberInTheInterpreter(Context<?> context) {
        Result result = run(context, COUNTRIES_IN_A_NAMED_SET);
        List<Position> positions = result.getAxes()[0].getPositions();
        assertEquals(List.of(), positions.stream().map(p -> p.get(0).getName()).toList());
    }
}
