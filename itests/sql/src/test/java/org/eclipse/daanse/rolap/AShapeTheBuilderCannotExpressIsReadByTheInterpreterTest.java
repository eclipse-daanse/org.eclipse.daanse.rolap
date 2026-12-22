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

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Some native reads have a shape the SQL builder finds it cannot express only while it builds the statement: a
 * TopCount whose context needs a constraint the builder has no form for, a crossing whose first set is an All member
 * (no table to start the joins from). The native evaluator declines then and the calc evaluates the set itself; the
 * query answers as the interpreter does instead of failing.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AShapeTheBuilderCannotExpressIsReadByTheInterpreterTest {

    private static Result run(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        return connection.execute(connection.parseQuery(mdx));
    }

    @Test
    void aTopCountUnderAWeekOfTheOtherTimeHierarchy(Context<?> context) {
        Result result = run(context, "WITH MEMBER [Measures].[F2] AS [Measures].[Unit Sales] SELECT {} ON COLUMNS,"
                + " TopCount([Product].[Product].[Product Subcategory].Members, 1, [Measures].[F2]) ON ROWS FROM [Sales 2]"
                + " WHERE ([Time].[Weekly].[1998])");
        assertThat(result.getAxes()[1].getPositions()).hasSize(1);
    }

    @Test
    void aTopCountOfDescendantsUnderADay(Context<?> context) {
        Result result = run(context, "SELECT {} ON COLUMNS, TopCount(Descendants([Product].[Product].[Food].[Canned Foods]"
                + ".[Canned Shrimp].[Shrimp], [Product].[Product].[Product Name]), 1, [Measures].[Warehouse Sales]) ON ROWS"
                + " FROM [Warehouse] WHERE ([Time].[Weekly].[1997].[1].[15])");
        assertThat(result.getAxes()[1].getPositions()).hasSize(1);
    }

    /** The months under a year of the other Time hierarchy are that year's twelve (auto-exists, SSAS q34b). */
    @Test
    void aFilterInsideARankOfACalculatedMeasure(Context<?> context) {
        Result result = run(context, "WITH MEMBER [Measures].[F1] AS Rank([Store].[Store].CurrentMember,"
                + " Filter([Store].[Store].[Store State].Members, 1 > [Measures].[Units Ordered])) SELECT {[Measures].[F1]}"
                + " ON COLUMNS, [Time].[Time].[Month].Members ON ROWS FROM [Warehouse] WHERE ([Time].[Weekly].[1997])");
        assertThat(result.getAxes()[1].getPositions()).hasSize(12);
        assertThat(result.getCell(new int[] { 0, 0 }).isError()).isFalse();
        assertThat(result.getCell(new int[] { 0, 0 }).getValue()).isEqualTo(0);
    }

    @Test
    void aCrossingThatStartsWithAnAllMember(Context<?> context) {
        // the cube's default measure on the columns: a query without cells has no non-empty tuple (SSAS)
        Result result = run(context, "SELECT {[Measures].[Unit Sales]} ON COLUMNS, NonEmptyCrossJoin({[Marital Status].[Marital Status]"
                + ".[All Marital Status]}, {[Customers].[Customers].[USA].[OR].[Milwaukie].[Jim Velasquez]}) ON ROWS"
                + " FROM [Sales Ragged]");
        assertThat(result.getAxes()[1].getPositions()).hasSize(1);
    }
}
