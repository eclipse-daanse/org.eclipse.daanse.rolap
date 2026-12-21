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
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A calculated measure that fixes members has a value only where its fixed coordinate has facts. NonEmptyCrossJoin
 * keeps the tuples whose cells have a value: the native read, joined to the facts at the tuple, answers more of them
 * when the fixed members lie in another hierarchy (the caller checks each one at the cells), and the wrong ones when
 * they lie in a hierarchy the crossing reads by a level (the read is refused).
 */
@RolapContextTest(FoodmartTestInstance.class)
class AMeasureThatFixesMembersIsCheckedAtItsCellsTest {

    private static List<String> rows(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getAxes()[1].getPositions().stream()
                .map(position -> String.join(" x ", position.stream().map(Member::getName).toList())).toList();
    }

    @Test
    void aPromotionFixedInTheMeasureLeavesTheStoreTypesWithoutIt(Context<?> context) {
        assertThat(rows(context, "WITH MEMBER [Measures].[F1] AS ([Promotions].[Promotions].[Unbeatable Price Savers],"
                + " [Measures].[Store Cost]) SELECT {[Measures].[F1]} ON COLUMNS, NonEmptyCrossJoin(Descendants("
                + "[Store Type].[Store Type].[All Store Types], [Store Type].[Store Type].[Store Type]),"
                + " {[Customers].[Customers].[USA]}) ON ROWS FROM [Sales]"))
                .containsExactly("Mid-Size Grocery x USA", "Small Grocery x USA", "Supermarket x USA");
    }

    @Test
    void aStoreFixedInTheMeasureHasNoUnitsOrderedInCanada(Context<?> context) {
        assertThat(rows(context, "WITH MEMBER [Measures].[F2] AS ([Store].[Store].[Canada], [Measures].[Units Ordered])"
                + " SELECT {[Measures].[F2]} ON COLUMNS, NonEmptyCrossJoin([Store Type].[Store Type].[All Store Types]"
                + ".Children, [Promotion Media].[Promotion Media].[(All)].Members) ON ROWS FROM [Warehouse and Sales]"))
                .isEmpty();
    }

    @Test
    void theWeekHierarchyFixedAtItsTopHasAValueInEveryYear(Context<?> context) {
        assertThat(rows(context, "WITH MEMBER [Measures].[F1] AS ([Time].[Weekly].[All Weeklys], [Measures].[Sales Count])"
                + " SELECT {[Measures].[F1]} ON COLUMNS, NonEmptyCrossJoin({[Product].[Product].[All Products]},"
                + " [Time].[Weekly].[Year].Members) ON ROWS FROM [Sales 2]"))
                .containsExactly("All Products x 1997", "All Products x 1998");
    }

    @Test
    void aStoreTypeFixedAtItsTopGivesHeadquartersItsValue(Context<?> context) {
        assertThat(rows(context, "WITH MEMBER [Measures].[F2] AS Sum(PeriodsToDate([Store Type].[Store Type]"
                + ".[Store Type], [Store Type].[Store Type].[All Store Types]), [Measures].[Warehouse Cost]) SELECT"
                + " {[Measures].[F2]} ON COLUMNS, NonEmptyCrossJoin(Descendants([Store Type].[Store Type]"
                + ".[All Store Types], [Store Type].[Store Type].[Store Type]), {[Time].[Time].[1997] : [Time].[Time]"
                + ".[1997]}) ON ROWS FROM [Warehouse]")).hasSize(6).contains("HeadQuarters x 1997");
    }

    @Test
    void theAllMediaBesideTheStatesOfACubeOverTwoGroups(Context<?> context) {
        assertThat(rows(context, "SELECT {[Measures].[Units Shipped], [Measures].[Profit Growth]} ON COLUMNS,"
                + " NON EMPTY CrossJoin([Customers].[Customers].[State Province].Members, [Promotion Media]"
                + ".[Promotion Media].[(All)].Members) ON ROWS FROM [Warehouse and Sales]"))
                .containsExactly("CA x All Media", "OR x All Media", "WA x All Media");
    }

    @Test
    void aWarehouseFixedInTheMeasureGivesEveryWarehouseItsValue(Context<?> context) {
        assertThat(rows(context, "WITH MEMBER [Measures].[F1] AS ([Warehouse].[Warehouse].[USA].[CA].[San Diego]"
                + ".[Jorgensen Service Storage], [Measures].[Store Invoice]) SELECT {[Measures].[F1]} ON COLUMNS,"
                + " NonEmptyCrossJoin([Warehouse].[Warehouse].[Mexico].[DF].[Mexico City].Children,"
                + " Ascendants([Time].[Weekly].[All Weeklys])) ON ROWS FROM [Warehouse]"))
                .containsExactly("Freeman And Co x All Weeklys");
    }
}
