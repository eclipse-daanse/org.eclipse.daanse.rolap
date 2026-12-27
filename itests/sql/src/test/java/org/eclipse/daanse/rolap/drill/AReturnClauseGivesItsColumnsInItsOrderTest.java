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
package org.eclipse.daanse.rolap.drill;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A drill-through with RETURN has exactly the fields it names as columns, in the order it names them, dimensions and
 * measures mixed -- as Analysis Services answers (RETURN Product, Web Sales Amount, Customer gives those three
 * columns in that order, though the WHERE names a year). Mondrian put the levels first, then the measures, then the
 * fields the cube does not have.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AReturnClauseGivesItsColumnsInItsOrderTest {

    private static List<String> columns(Context<?> context, String mdx) throws SQLException {
        List<String> labels = new ArrayList<>();
        try (ResultSet rs = context.getConnectionWithDefaultRole().createStatement().executeQuery(mdx,
                Optional.empty(), null)) {
            for (int c = 1; c <= rs.getMetaData().getColumnCount(); c++) {
                labels.add(rs.getMetaData().getColumnLabel(c));
            }
        }
        return labels;
    }

    @Test
    void aMeasureNamedFirstIsTheFirstColumn(Context<?> context) throws SQLException {
        assertThat(columns(context, "DRILLTHROUGH SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales]"
                + " WHERE [Time].[1997].[Q1].[1] RETURN [Measures].[Unit Sales], [Customers].[Country]"))
                .containsExactly("Unit Sales", "Country");
    }

    @Test
    void levelsAndMeasuresStandInTheOrderNamed(Context<?> context) throws SQLException {
        assertThat(columns(context, "DRILLTHROUGH SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales]"
                + " WHERE [Time].[1997].[Q1].[1]"
                + " RETURN [Customers].[Country], [Measures].[Unit Sales], [Gender].[Gender], [Measures].[Store Cost]"))
                .containsExactly("Country", "Unit Sales", "Gender", "Store Cost");
    }

    /** A field the cube of the cell does not have stands where RETURN names it, empty. */
    @Test
    void aFieldTheCellsCubeDoesNotHaveStandsWhereItIsNamed(Context<?> context) throws SQLException {
        assertThat(columns(context, "DRILLTHROUGH SELECT {[Measures].[Unit Sales]} ON COLUMNS"
                + " FROM [Warehouse and Sales] WHERE ([Gender].[F], [Time].[1997].[Q1].[1])"
                + " RETURN [Gender].[Gender], [Measures].[Unit Sales], [Measures].[Warehouse Sales], [Time].[Year],"
                + " [Warehouse].[Country]"))
                .containsExactly("Gender", "Unit Sales", "Warehouse Sales", "Year", "Country");
    }
}
