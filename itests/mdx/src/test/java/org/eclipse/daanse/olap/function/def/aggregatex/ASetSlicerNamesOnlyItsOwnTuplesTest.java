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
package org.eclipse.daanse.olap.function.def.aggregatex;

import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A slicer made of several tuples reads exactly those tuples, in the relational art.
 *
 * <p>Gender has exactly F and M below All, and Marital Status exactly M and S. Naming (F, M) and (M, S)
 * in the slicer puts a whole group of children at each place, which invites writing the slicer as
 * (All Gender, All Marital Status) -- and that is the whole cube. The relational art turns the slicer tuples
 * into the SQL predicate, so a shortening that names the wrong tuples reads the wrong rows.
 *
 * <p>The numbers are not written down: the two cells are read on their own and added, so the case holds
 * against any data set in which the two are not the whole.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASetSlicerNamesOnlyItsOwnTuplesTest {

    private static final String MEASURE = "SELECT {[Measures].[Unit Sales]} ON COLUMNS FROM [Sales] ";
    private static final String F_M = "([Gender].[Gender].[F], [Marital Status].[Marital Status].[M])";
    private static final String M_S = "([Gender].[Gender].[M], [Marital Status].[Marital Status].[S])";
    private static final String F_S = "([Gender].[Gender].[F], [Marital Status].[Marital Status].[S])";
    private static final String M_M = "([Gender].[Gender].[M], [Marital Status].[Marital Status].[M])";

    private static double read(Connection connection, String mdx) {
        Object value = executeQuery(connection, mdx).getCell(new int[] { 0 }).getValue();
        return ((Number) value).doubleValue();
    }

    /** Two tuples on the diagonal read the two cells they name, and not the whole cube. */
    @Test
    void twoTuplesOnTheDiagonalReadTheirTwoCells(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        double fm = read(connection, MEASURE + "WHERE " + F_M);
        double ms = read(connection, MEASURE + "WHERE " + M_S);
        double whole = read(connection, MEASURE);
        assertTrue(fm + ms < whole, "the two cells must be less than the whole, or the case shows nothing");

        double diagonal = read(connection, MEASURE + "WHERE {" + F_M + ", " + M_S + "}");

        assertEquals(fm + ms, diagonal, 0.0, "the slicer reads the two tuples it names");
        assertNotEquals(whole, diagonal, 0.0, "and not the whole cube the two groups could be written as");
    }

    /** All four tuples are the whole cube, and may be read as it. */
    @Test
    void allFourTuplesAreTheWholeCube(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        double whole = read(connection, MEASURE);

        double four = read(connection,
                MEASURE + "WHERE {" + F_M + ", " + F_S + ", " + M_M + ", " + M_S + "}");

        assertEquals(whole, four, 0.0);
    }

    /** Three of the four read three cells, not the whole. */
    @Test
    void threeOfFourReadThreeCells(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        double expected = read(connection, MEASURE + "WHERE " + F_M)
                + read(connection, MEASURE + "WHERE " + F_S)
                + read(connection, MEASURE + "WHERE " + M_M);

        double three = read(connection, MEASURE + "WHERE {" + F_M + ", " + F_S + ", " + M_M + "}");

        assertEquals(expected, three, 0.0);
    }
}
