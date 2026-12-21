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
 * A Filter whose condition names a member ({@code CurrentMember IS m}) is read natively as a list of keys. An All
 * member has no key: as the condition it fell away, as the set it let the facts decide. Both are left to the calc.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AFilterOverAnAllMemberIsTheCalcsTest {

    private static int positions(Context<?> context, String mdx, int axis) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getAxes()[axis].getPositions().size();
    }

    @Test
    void noIncomeIsTheAllMember(Context<?> context) {
        assertThat(positions(context, "SELECT {} ON COLUMNS, Filter(Filter([Yearly Income].[Yearly Income]"
                + ".[Yearly Income].Members, [Yearly Income].[Yearly Income].CurrentMember IS [Yearly Income]"
                + ".[Yearly Income].[All Yearly Incomes]), 1 > 0) ON ROWS FROM [Sales Ragged]", 1)).isZero();
    }

    @Test
    void theAllMemberIsNoGender(Context<?> context) {
        assertThat(positions(context, "SELECT NonEmptyCrossJoin({[Product].[Product].[Non-Consumable]},"
                + " Filter({[Gender].[Gender].[All Gender]}, [Gender].[Gender].CurrentMember IS [Gender].[Gender].[F]))"
                + " ON COLUMNS FROM [Sales 2]", 0)).isZero();
    }
}
