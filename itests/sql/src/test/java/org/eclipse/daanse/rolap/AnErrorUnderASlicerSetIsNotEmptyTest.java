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
 * A formula asks the current customer while the slicer holds two customers: each of its cells is that error, also in
 * 1998, where Sales Ragged has no facts. An error is not empty; the native read kept only the year with facts.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnErrorUnderASlicerSetIsNotEmptyTest {

    @Test
    void bothYearsShowTheError(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("WITH MEMBER [Measures].[F1] AS"
                + " Aggregate(Filter({[Promotions].[Promotions].[All Promotions]},"
                + " [Customers].[Customers].CurrentMember.Level.Ordinal > 1), [Measures].[Store Sales])"
                + " SELECT {[Measures].[F1]} ON COLUMNS, NON EMPTY [Time].[Weekly].[All Weeklys].Children ON ROWS"
                + " FROM [Sales Ragged] WHERE {[Customers].[Customers].[USA],"
                + " [Customers].[Customers].[USA].[OR].[Albany].[Susan Surniak]}"));
        assertThat(result.getAxes()[1].getPositions()).hasSize(2);
    }
}
