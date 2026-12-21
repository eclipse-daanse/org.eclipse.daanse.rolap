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
 * In [Warehouse and Sales] the warehouse measures do not reach the customer's yearly income, and the cube leaves no
 * unrelated dimension standing: under a slicer on an income every warehouse cell is empty, so no row is non-empty.
 * The native reading joined the warehouse facts and left out the income it cannot join, and gave seven rows with
 * empty cells.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASlicerOnADimensionTheMeasureDoesNotReachEmptiesTheRowsTest {

    private static int rows(Connection connection, String set) {
        Result result = connection.execute(connection.parseQuery("SELECT {[Measures].[Warehouse Profit]} ON COLUMNS, "
                + set + " ON ROWS FROM [Warehouse and Sales] WHERE ([Yearly Income].[Yearly Income].[$10K - $30K])"));
        return result.getAxes()[1].getPositions().size();
    }

    @Test
    void noRowIsNonEmpty(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        String pairs = "[Time].[Time].[Quarter].Members, Descendants([Time].[Weekly].[1997].[41], [Time].[Weekly].[Day])";
        assertThat(rows(connection, "NonEmptyCrossJoin(" + pairs + ")")).isZero();
        assertThat(rows(connection, "NON EMPTY CrossJoin(" + pairs + ")")).isZero();
        connection.close();
    }
}
