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

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A statement answers the same when it runs a second time, with the cells warm. The slicer is a calculated member of
 * the Product hierarchy that aggregates the two departments a BottomCount over a count of a non-empty set picks; the
 * count is read natively for each department, the department the context member of the hierarchy the slicer member
 * stands on. Once a read under the resolved slicer member mixed the two: the family of the department beside the
 * departments of the slicer, and the second run answered 3,047.966.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AStatementRunTwiceAnswersTheSameTest {

    private static final String STATEMENT = "WITH MEMBER [Product].[Product].[C2] AS Aggregate(BottomCount("
            + "[Product].[Product].[Product Department].Members, 2, Count(NonEmpty([Warehouse].[Warehouse].[USA].[CA]"
            + ".Children, {[Measures].[Warehouse Sales]}), EXCLUDEEMPTY))) SELECT {[Store Type].[Store Type]"
            + ".[All Store Types]} ON COLUMNS FROM [Warehouse] WHERE ([Product].[Product].[C2])";

    private static double value(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(STATEMENT));
        return ((Number) result.getCell(new int[] { 0 }).getValue()).doubleValue();
    }

    @Test
    void theSecondRunOfABottomCountInTheSlicerAnswersAsTheFirst(Context<?> context) {
        double first = value(context);
        double second = value(context);
        assertEquals(869.695, first, 0.001, "the first run");
        assertEquals(first, second, 0.001, "the second run");
    }
}
