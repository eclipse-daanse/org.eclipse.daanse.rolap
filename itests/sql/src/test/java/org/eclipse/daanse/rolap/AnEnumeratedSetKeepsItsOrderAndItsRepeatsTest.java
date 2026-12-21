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

import java.util.Comparator;
import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A set named member by member keeps what it names, as Analysis Services does:
 * CrossJoin under NON EMPTY keeps a member named twice twice and the order the set gives; NonEmptyCrossJoin keeps the
 * order and gives each tuple once. The native read answers each member once and in the order of the hierarchy, so
 * such a list is left to the calc.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnEnumeratedSetKeepsItsOrderAndItsRepeatsTest {

    private static List<String> rows(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        int axis = result.getAxes().length - 1;
        return result.getAxes()[axis].getPositions().stream()
                .map(position -> String.join(" x ", position.stream().map(Member::getName).toList())).toList();
    }

    @Test
    void crossJoinUnderNonEmptyKeepsAMemberNamedTwice(Context<?> context) {
        assertThat(rows(context, "SELECT {[Measures].[Avg Salary]} ON COLUMNS, NON EMPTY CrossJoin("
                + "{[Department].[Department].[All Departments], [Department].[Department].[All Departments]},"
                + " {[Time].[Time].[1998]}) ON ROWS FROM [HR]"))
                .containsExactly("All Departments x 1998", "All Departments x 1998");
    }

    @Test
    void nonEmptyCrossJoinGivesEachTupleOnce(Context<?> context) {
        // the cube's default measure on the columns: a query without cells has no non-empty tuple (SSAS)
        assertThat(rows(context, "SELECT {[Measures].[Sales Count]} ON COLUMNS, NonEmptyCrossJoin({[Time].[Time].[1997].[Q4],"
                + " [Time].[Time].[1997].[Q4]}, Descendants([Product].[Product].[Food].[Baked Goods].[Bread].[Bagels],"
                + " [Product].[Product].[Product Name])) ON ROWS FROM [Sales 2]")).hasSize(5).doesNotHaveDuplicates();
    }

    @Test
    void nonEmptyCrossJoinKeepsTheOrderTheSetGives(Context<?> context) {
        assertThat(rows(context, "SELECT {[Measures].[Unit Sales]} ON COLUMNS, NonEmptyCrossJoin({[Product].[Product].[Non-Consumable]"
                + ".[Health and Hygiene].[Pain Relievers].[Acetominifen], [Product].[Product].[Food].[Canned Foods]"
                + ".[Canned Shrimp].[Shrimp]}, {[Store Type].[Store Type].[Deluxe Supermarket]}) ON ROWS FROM [Sales Ragged]"))
                .containsExactly("Acetominifen x Deluxe Supermarket", "Shrimp x Deluxe Supermarket");
    }

    @Test
    void aLevelBesideAListKeepsTheOrderOfTheLevel(Context<?> context) {
        List<String> rows = rows(context, "SELECT NonEmptyCrossJoin({[Education Level].[Education Level].[Graduate Degree],"
                + " [Education Level].[Education Level].[Bachelors Degree]}, [Store Size in SqFt].[Store Size in SQFT]"
                + ".[Store Sqft].Members) ON COLUMNS FROM [Sales Ragged]");
        List<String> sizes = rows(context, "SELECT [Store Size in SqFt].[Store Size in SQFT].[Store Sqft].Members ON COLUMNS"
                + " FROM [Sales Ragged]");
        assertThat(rows.get(0)).startsWith("Graduate Degree x ");
        // within each education level the sizes stand in the order of their level, numbers as numbers
        for (String level : List.of("Graduate Degree", "Bachelors Degree")) {
            List<String> mine = rows.stream().filter(r -> r.startsWith(level + " x ")).map(r -> r.substring(level.length() + 3))
                    .toList();
            assertThat(mine).isSortedAccordingTo(Comparator.comparingInt(sizes::indexOf));
        }
    }

    @Test
    void crossJoinUnderNonEmptyKeepsTheOrderTheSetGives(Context<?> context) {
        assertThat(rows(context, "SELECT {[Measures].[Store Invoice]} ON COLUMNS, NON EMPTY CrossJoin("
                + "{[Product].[Product].[Drink]}, {[Time].[Time].[1997].[Q2], [Time].[Time].[1997].[Q1]}) ON ROWS"
                + " FROM [Warehouse]")).containsExactly("Drink x Q2", "Drink x Q1");
    }
}
