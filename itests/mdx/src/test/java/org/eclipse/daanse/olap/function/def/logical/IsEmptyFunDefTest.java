/*
 * Copyright (c) 2024 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.olap.function.def.logical;

import static org.eclipse.daanse.rolap.testkit.assertions.MdxAssert.assertThatExpr;
import static org.eclipse.daanse.rolap.testkit.assertions.MdxAssert.assertThatQuery;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

@RolapContextTest(FoodmartTestInstance.class)
class IsEmptyFunDefTest {
    @Test
    void testIsEmptyWithAggregate(Context<?> context) {
        assertThatQuery(context.getConnectionWithDefaultRole(),
            "WITH MEMBER [gender].[foo] AS 'isEmpty(Aggregate({[Gender].m}))' "
                + "SELECT {Gender.foo} on 0 from sales")
            .returnsGrid(
            "Axis #0:\n"
                + "{}\n"
                + "Axis #1:\n"
                + "{[Gender].[Gender].[foo]}\n"
                + "Row #0: false\n" );
    }

    @Test
    void testIsEmpty(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        assertThatExpr(connection, "Sales", "[Gender].[All Gender].Parent IS NULL").isTrue();

        // Any functions that return a member from parameters that
        // include a member and that member is NULL also give a NULL.
        // Not a runtime exception.
        assertThatExpr(connection, "Sales",
            "[Gender].CurrentMember.Parent.NextMember IS NULL")
            .isTrue();
    }

    /** MONDRIAN-207: a tuple with a NULL member and IS EMPTY / IS NULL; the empty set counts 0. */
    @Test
    @Disabled("MONDRIAN-207: IS EMPTY and IS NULL of tuples with a NULL member")
    void testIsEmptyOfTuplesWithANullMember(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        // When resolving a tuple's value in the cube, if there is
        // at least one NULL member in the tuple should return a
        // NULL cell value.
        assertThatExpr(connection, "Sales",
            "IsEmpty(([Time].currentMember.Parent, [Measures].[Unit Sales]))")
            .isFalse();
        assertThatExpr(connection, "Sales",
            "IsEmpty(([Time].currentMember, [Measures].[Unit Sales]))")
            .isFalse();

        // EMPTY refers to a genuine cell value that exists in the cube space,
        // and has no NULL members in the tuple,
        // but has no fact data at that crossing,
        // so it evaluates to EMPTY as a cell value.
        assertThatExpr(connection, "Sales",
            "IsEmpty(\n"
                + " ([Time].[1997].[Q4].[12],\n"
                + "  [Product].[All Products].[Drink].[Alcoholic Beverages].[Beer and Wine].[Beer].[Portsmouth].[Portsmouth "
                + "Imported Beer],\n"
                + "  [Store].[All Stores].[USA].[WA].[Bellingham]))").isTrue();
        assertThatExpr(connection, "Sales",
            "IsEmpty(\n"
                + " ([Time].[1997].[Q4].[11],\n"
                + "  [Product].[All Products].[Drink].[Alcoholic Beverages].[Beer and Wine].[Beer].[Portsmouth].[Portsmouth "
                + "Imported Beer],\n"
                + "  [Store].[All Stores].[USA].[WA].[Bellingham]))").isFalse();

        // The empty set is neither EMPTY nor NULL.
        // should give 0 as a result, not NULL and not EMPTY.
        assertThatQuery(connection,
            "WITH SET [empty set] AS '{}'\n"
                + " MEMBER [Measures].[Set Size] AS 'Count([empty set])'\n"
                + " MEMBER [Measures].[Set Size Is Empty] AS 'CASE WHEN IsEmpty([Measures].[Set Size]) THEN 1 ELSE 0 END '\n"
                + "SELECT [Measures].[Set Size] on columns")
            .returnsGrid( "" );

        assertThatQuery(connection,
            "WITH SET [empty set] AS '{}'\n"
                + "WITH MEMBER [Measures].[Set Size] AS 'Count([empty set])'\n"
                + "SELECT [Measures].[Set Size] on columns")
            .returnsGrid( "" );
        // Does this yield EMPTY, 5, NULL or ERROR?

        // Lastly, IS NULL and IS EMPTY are both legal and
        // distinct.  <<Object>> IS {<<Object>> | NULL}  and
        // <<Value>> IS EMPTY.
        // E.g.
        // a)  [Time].CurrentMember.Parent IS [Time].[Year].[2004]
        // is also a perfectly legal expression and better than
        // [Time].CurrentMember.Parent.Name="2004".
        // b) ([Measures].[Sales],[Time].FirstSibling) IS EMPTY is
        // a legal expression.


        // Microsoft's site says that the EMPTY value participates in 3 value
        // logic e.g. TRUE AND EMPTY gives EMPTY, FALSE AND EMPTY gives FALSE.
        // todo: test for this
    }

}
