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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * An aggregate over the empty set is empty where there are facts too. As a measure under NON EMPTY it leaves no tuple,
 * as a slicer member it empties every cell, and a ranking over empty cells keeps the order of its set; read over the
 * facts natively, both kept what the facts had.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnAggregateOfNothingIsEmptyEverywhereTest {

    private static Result run(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        return connection.execute(connection.parseQuery(mdx));
    }

    @Test
    void aMeasureOverNothingLeavesNoTuple(Context<?> context) {
        assertThat(run(context, "WITH MEMBER [Measures].[F1] AS Aggregate({}, [Measures].[Warehouse Cost]) SELECT"
                + " {[Measures].[F1]} ON ROWS, NON EMPTY [Time].[Weekly].[1997].[13].Children * [Store Size in SQFT]"
                + ".[Store Size in SQFT].[All Store Size in SQFTs].Children ON COLUMNS FROM [Warehouse and Sales]")
                .getAxes()[0].getPositions()).isEmpty();
    }

    /** A set that evaluates to nothing is the empty set too, written as an Except of the All member from itself. */
    @Test
    void aSlicerOverASetThatHoldsNothingLeavesTheMonthsInTheirOrder(Context<?> context) {
        List<String> months = run(context, "WITH MEMBER [Yearly Income].[Yearly Income].[C1] AS"
                + " Aggregate(Except({[Yearly Income].[Yearly Income].[All Yearly Incomes]},"
                + " {[Yearly Income].[Yearly Income].[All Yearly Incomes]})) SELECT {} ON COLUMNS,"
                + " TopCount([Time].[Time].[Month].Members, 4, [Measures].[Unit Sales]) ON ROWS FROM [Sales]"
                + " WHERE ([Yearly Income].[Yearly Income].[C1])").getAxes()[1].getPositions().stream()
                .map(Position::getFirst).map(Member::getUniqueName).toList();
        assertThat(months).containsExactly("[Time].[Time].[1997].[Q1].[1]", "[Time].[Time].[1997].[Q1].[2]",
                "[Time].[Time].[1997].[Q1].[3]", "[Time].[Time].[1997].[Q2].[4]");
    }

    /** A formula the query defines but shows nowhere does not decide which tuples the cells keep. */
    @Test
    void aFormulaShownNowhereLeavesTheCrossingAsItIs(Context<?> context) {
        String crossing = "SELECT NON EMPTY [Time].[Weekly].[1997].[13].Children * [Store Size in SQFT]"
                + ".[Store Size in SQFT].[All Store Size in SQFTs].Children ON COLUMNS FROM [Warehouse and Sales]";
        int without = run(context, crossing).getAxes()[0].getPositions().size();
        assertThat(run(context, "WITH MEMBER [Measures].[F1] AS [Measures].[Warehouse Cost] " + crossing)
                .getAxes()[0].getPositions()).hasSize(without);
    }

    @Test
    void aSlicerOverNothingLeavesTheMonthsInTheirOrder(Context<?> context) {
        List<String> months = run(context, "WITH MEMBER [Yearly Income].[Yearly Income].[C1] AS Aggregate({}) SELECT {}"
                + " ON COLUMNS, TopCount([Time].[Time].[Month].Members, 4, [Measures].[Unit Sales]) ON ROWS FROM [Sales]"
                + " WHERE ([Yearly Income].[Yearly Income].[C1])").getAxes()[1].getPositions().stream()
                .map(Position::getFirst).map(Member::getUniqueName).toList();
        assertThat(months).containsExactly("[Time].[Time].[1997].[Q1].[1]", "[Time].[Time].[1997].[Q1].[2]",
                "[Time].[Time].[1997].[Q1].[3]", "[Time].[Time].[1997].[Q2].[4]");
    }
}
