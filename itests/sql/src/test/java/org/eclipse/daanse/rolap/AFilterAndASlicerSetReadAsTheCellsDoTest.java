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
 * Three native reads that answered other members than the cells: IsEmpty of a constant is false everywhere, so
 * NOT IsEmpty(1) holds at a member without facts; CurrentMember IS a year holds for no month; and a calculated slicer
 * member over a member and its ancestor stands for the ancestor's facts, as Analysis Services aggregates
 * ({Boats, All Products} is All Products).
 */
@RolapContextTest(FoodmartTestInstance.class)
class AFilterAndASlicerSetReadAsTheCellsDoTest {

    private static int positions(Context<?> context, String mdx, int axis) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getAxes()[axis].getPositions().size();
    }

    @Test
    void notIsEmptyOfAConstantKeepsTheCitiesWithoutFacts(Context<?> context) {
        assertThat(positions(context, "SELECT {} ON COLUMNS, Filter(Descendants([Store].[Store].[All Stores],"
                + " [Store].[Store].[Store City]), (NOT ([Measures].[Grocery Sqft] >= 10000) AND NOT (IsEmpty(1))))"
                + " ON ROWS FROM [Store]", 1)).isEqualTo(positions(context, "SELECT {} ON COLUMNS,"
                        + " Filter(Descendants([Store].[Store].[All Stores], [Store].[Store].[Store City]),"
                        + " NOT ([Measures].[Grocery Sqft] >= 10000)) ON ROWS FROM [Store]", 1));
    }

    @Test
    void noMonthIsTheYear(Context<?> context) {
        assertThat(positions(context, "SELECT Filter(Filter([Time].[Time].[Month].Members, [Time].[Time].CurrentMember"
                + " IS [Time].[Time].[1997]), [Measures].[Store Cost] > 1) ON COLUMNS FROM [Sales 2]", 0)).isZero();
    }

    @Test
    void aMonthBesideItsYearStandsForTheYear(Context<?> context) {
        assertThat(positions(context, "WITH MEMBER [Time].[Time].[C3] AS Aggregate(Ascendants([Time].[Time].[1997]"
                + ".[Q1].[1])) SELECT NonEmpty([Time].[Weekly].[1997].Children, {[Measures].[Promotion Sales]}) ON COLUMNS"
                + " FROM [Sales] WHERE ([Time].[Time].[C3])", 0)).isEqualTo(52);
    }

    @Test
    void aWarehouseBesideAllWarehousesStandsForAll(Context<?> context) {
        assertThat(positions(context, "WITH MEMBER [Warehouse].[Warehouse].[C1] AS Aggregate({[Warehouse].[Warehouse]"
                + ".[Mexico].[DF], [Warehouse].[Warehouse].[All Warehouses]}) SELECT {[Measures].[Supply Time]} ON COLUMNS,"
                + " NON EMPTY [Time].[Time].[1997].Children ON ROWS FROM [Warehouse] WHERE ([Warehouse].[Warehouse].[C1])",
                1)).isEqualTo(4);
    }
}
