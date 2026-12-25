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
package org.eclipse.daanse.olap.function.def.root;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

/**
 * Root over FoodMart: a share of the store total written as (Root([Store]), measure); the
 * root of Time, which has no All member, is its default year.
 */
@RolapContextTest(FoodmartTestInstance.class)
class RootFunDefTest {

    @Test
    void aShareOfTheRootOfADimension(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(
            "WITH MEMBER [Measures].[Share] AS [Measures].[Unit Sales] / (Root([Store]), [Measures].[Unit Sales])\n"
                + "  MEMBER [Measures].[Year] AS Root([Time]).Item(0).Name\n"
                + "SELECT {[Measures].[Share], [Measures].[Year]} ON COLUMNS, {[Store].[Store].[USA].[CA]} ON ROWS\n"
                + "FROM [Sales]"));
        assertThat(((Number) result.getCell(new int[] { 0, 0 }).getValue()).doubleValue())
            .isCloseTo(74748d / 266773d, Offset.offset(1e-9));
        assertThat(result.getCell(new int[] { 1, 0 }).getValue()).isEqualTo("1997");
    }
}
