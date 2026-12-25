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
 * An empty cell compares as nought (SSAS; the comparison operators do the same). A Filter whose condition holds for an
 * empty cell keeps the members without facts, so it cannot be read by SQL that joins the fact table: that read leaves
 * them out. A condition false for an empty cell ({@code [m] > 0}) stays native.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ANativeFilterKeepsWhatAnEmptyCellSatisfiesTest {

    private static List<String> rows(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        int axis = result.getAxes().length - 1;
        return result.getAxes()[axis].getPositions().stream().map(Position::getFirst).map(Member::getName).toList();
    }

    @Test
    void lessThanANumberKeepsTheStoresWithoutWarehouseFacts(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(rows(connection, "SELECT {} ON COLUMNS, Filter([Store].[Store].[Mexico].Children,"
                + " [Measures].[Warehouse Cost] < 50000) ON ROWS FROM [Warehouse]"))
                .containsExactlyElementsOf(rows(connection, "SELECT {} ON COLUMNS, [Store].[Store].[Mexico].Children"
                        + " ON ROWS FROM [Warehouse]"));
    }

    @Test
    void atLeastNoughtKeepsTheQuartersWithoutFacts(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(rows(connection, "SELECT Filter([Time].[Time].[Quarter].Members, [Measures].[Customer Count] >= 0)"
                + " ON COLUMNS FROM [Sales 2]")).hasSize(8);
    }

    @Test
    void aNumberAboveTheMeasureKeepsTheStoreTypeWithoutCustomers(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(rows(connection, "SELECT {} ON COLUMNS, Filter(Descendants([Store Type].[Store Type].[All Store Types],"
                + " [Store Type].[Store Type].[Store Type]), 1 > [Measures].[Customer Count]) ON ROWS FROM [Sales Ragged]"))
                .containsExactly("HeadQuarters");
    }

    @Test
    void aConditionFalseOnEmptyLeavesTheMembersWithoutFactsOut(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(rows(connection, "SELECT {} ON COLUMNS, Filter(Descendants([Store Type].[Store Type].[All Store Types],"
                + " [Store Type].[Store Type].[Store Type]), [Measures].[Customer Count] > 0) ON ROWS FROM [Sales Ragged]"))
                .doesNotContain("HeadQuarters").isNotEmpty();
    }

    /** Nought over an empty denominator is infinite as any number is (DivideCalc), not NaN: HeadQuarters stays. */
    @Test
    void noughtOverAnEmptyCellIsInfinite(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(connection.execute(connection.parseQuery("SELECT {} ON COLUMNS, Filter(Descendants([Store Type]"
                + ".[Store Type].[All Store Types], [Store Type].[Store Type].[Store Type]), (0 / [Measures].[Store Sales])"
                + " > [Measures].[Customer Count]) ON ROWS FROM [Sales Ragged]")).getAxes()[1].getPositions().stream()
                .map(position -> position.get(0).getName()).toList()).contains("HeadQuarters");
    }

    /**
     * The headquarters have a store row without grocery space: a fact whose measure is empty. A number over the
     * empty measure is infinite and the sum with a number is that number, so neither is empty; SQL arithmetic is
     * NULL as soon as an operand is, and its IS NULL kept the headquarters.
     */
    @Test
    void anExpressionOverAnEmptyMeasureIsNotEmptyWhereSqlIsNull(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThat(rows(connection, "SELECT Filter([Store Type].[Store Type].[Store Type].Members,"
                + " IsEmpty((100 / [Measures].[Grocery Sqft]))) ON COLUMNS FROM [Store]")).isEmpty();
        assertThat(rows(connection, "SELECT Filter([Store Type].[Store Type].[Store Type].Members,"
                + " IsEmpty([Measures].[Grocery Sqft] + 1)) ON COLUMNS FROM [Store]")).isEmpty();
        assertThat(rows(connection, "SELECT Filter([Store Type].[Store Type].[Store Type].Members,"
                + " IsEmpty([Measures].[Grocery Sqft] * 2)) ON COLUMNS FROM [Store]")).containsExactly("HeadQuarters");
    }
}
