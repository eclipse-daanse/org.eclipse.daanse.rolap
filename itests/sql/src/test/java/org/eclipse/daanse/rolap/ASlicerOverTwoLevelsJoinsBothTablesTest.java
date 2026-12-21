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
 * A set in the slicer whose members stand on two levels of a snowflake -- a product name and a product family -- reads
 * the columns of both tables, so both are joined: the read of the gender members under it named
 * product_class.product_family without joining product_class.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASlicerOverTwoLevelsJoinsBothTablesTest {

    @Test
    void theGendersAreReadUnderAProductAndAFamily(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("SELECT {[Measures].[Store Sales],"
                + " [Measures].[Sales Count]} ON COLUMNS, NON EMPTY Intersect({[Gender].[Gender].[F]},"
                + " [Gender].[Gender].[All Gender].Children) ON ROWS FROM [Sales 2] WHERE {[Product].[Product].[Food]"
                + ".[Dairy].[Dairy].[Yogurt].[Carlson].[Carlson Blueberry Yogurt], [Product].[Product].[Drink]}"));
        assertThat(result.getAxes()[1].getPositions()).hasSize(1);
    }
}
