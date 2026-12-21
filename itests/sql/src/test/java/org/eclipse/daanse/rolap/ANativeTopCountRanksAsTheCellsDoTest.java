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
 * TopCount ranks by the values of the cells. An order that has a value at a member without facts -- 0 - [Store Sales]
 * is nought there, 10000 / [Store Cost] infinite -- cannot be ranked by SQL joined to the facts, and a ragged
 * hierarchy gave fewer members than rows read; both are left to the calc.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ANativeTopCountRanksAsTheCellsDoTest {

    private static List<String> names(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getAxes()[result.getAxes().length - 1].getPositions().stream().map(Position::getFirst)
                .map(Member::getName).toList();
    }

    @Test
    void theStoreTypeWithoutSalesHasTheLargestNegation(Context<?> context) {
        assertThat(names(context, "SELECT {} ON COLUMNS, TopCount([Store Type].[Store Type].[All Store Types].Children, 5,"
                + " (0 - [Measures].[Store Sales])) ON ROWS FROM [Sales Ragged]"))
                .containsExactly("HeadQuarters", "Small Grocery", "Mid-Size Grocery", "Gourmet Supermarket",
                        "Deluxe Supermarket");
    }

    @Test
    void aCustomerWithoutCostsHasAnInfiniteQuotient(Context<?> context) {
        assertThat(names(context, "SELECT TopCount([Customers].[Customers].[USA].[WA].[Burien].Children, 5,"
                + " (10000 / [Measures].[Store Cost])) ON COLUMNS FROM [Sales Ragged]"))
                .containsExactly("Amanda Svee", "Berniece Rafferty", "Brian Derrickson", "Colin Noonan",
                        "Crystal McCafferty");
    }

    @Test
    void aConstantMeasureKeepsTheOrderOfTheSet(Context<?> context) {
        assertThat(names(context, "WITH MEMBER [Measures].[F1] AS 1000 SELECT TopCount([Store].[Store].[USA].[WA]"
                + ".[Spokane].Children, 4, [Measures].[F1]) ON COLUMNS FROM [Store]")).containsExactly("Store 16");
        assertThat(names(context, "WITH MEMBER [Measures].[F1] AS 1 SELECT {} ON COLUMNS, TopCount([Customers]"
                + ".[Customers].[Country].Members, 4, [Measures].[F1]) ON ROWS FROM [Sales Ragged]"))
                .containsExactly("Canada", "Mexico", "USA");
    }

    @Test
    void anIIfOverAConstantKeepsTheOrderOfTheSet(Context<?> context) {
        assertThat(names(context, "WITH MEMBER [Measures].[F1] AS 100 SELECT {} ON COLUMNS, TopCount([Customers]"
                + ".[Customers].[State Province].Members, 1, IIf([Measures].[F1] >= 50000, [Measures].[Profit], 1000))"
                + " ON ROWS FROM [Sales]")).containsExactly("BC");
    }

    /** The member with the null key stands where its value puts it, second; the reader put it first. */
    @Test
    void theStoresWithoutASizeRankByTheirSales(Context<?> context) {
        assertThat(names(context, "SELECT {} ON COLUMNS, TopCount([Store Size in SQFT].[Store Size in SQFT]"
                + ".[Store Sqft].Members, 2, [Measures].[Store Sales]) ON ROWS FROM [Sales]"))
                .containsExactly("27694", "#null");
    }

    /**
     * Yakima has a mid-size grocery whose grocery area is null: its cell is empty like those of the cities without one,
     * and the empty cells keep the order of the set.
     */
    @Test
    void aFactWithoutAValueRanksWithTheEmptyCells(Context<?> context) {
        assertThat(names(context, "SELECT {} ON COLUMNS, TopCount([Store].[Store].[Store City].Members, 5,"
                + " [Measures].[Grocery Sqft]) ON ROWS FROM [Store] WHERE ([Store Type].[Store Type].[Mid-Size Grocery])"))
                .containsExactly("Hidalgo", "Victoria", "Mexico City", "Vancouver", "San Andres");
    }

    @Test
    void aRaggedHierarchyGivesTheCountItIsAskedFor(Context<?> context) {
        assertThat(names(context, "SELECT {} ON COLUMNS, TopCount([Geography].[Geography].[City].Members, 5,"
                + " [Measures].[Unit Sales]) ON ROWS FROM [Sales Ragged]")).hasSize(5).contains("Seattle");
    }
}
