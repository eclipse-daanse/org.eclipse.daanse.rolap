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
 * A calculated slicer member over a city and a state: the facts of Salem and of all of Washington. Read natively per
 * column the set became city IN (Salem) AND state IN (OR, WA) and Washington lost its other cities.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnAggregateSlicerOverTwoLevelsTest {

    @Test
    void theWarehousesOfOregonAndWashingtonStay(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("WITH MEMBER [Store].[Store].[C1] AS"
                + " Aggregate({[Store].[Store].[USA].[OR].[Salem], [Store].[Store].[USA].[WA]}) SELECT {} ON COLUMNS,"
                + " NonEmpty([Warehouse].[Warehouse].[USA].Children, {[Measures].[Store Invoice]}) ON ROWS"
                + " FROM [Warehouse] WHERE ([Store].[Store].[C1])"));
        assertThat(result.getAxes()[1].getPositions()).hasSize(2);
    }
}
