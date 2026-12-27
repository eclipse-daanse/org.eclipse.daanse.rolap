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
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A drill-through on a cell of a virtual cube reads the facts of the measure's base cube; a RETURN field of a hierarchy
 * that base cube has carries its value there, and only a field of a hierarchy it lacks is empty (ANALYZER-3017). The
 * RETURN fields are resolved against the virtual cube, whose hierarchies are its own objects: the base cube must
 * recognise them by name, as it already does for a measure. Found on MySQL/MariaDB ({@code
 * DrillThroughTest#testDrillthroughVirtualCubeWithReturnClause}, which returns early on every other database); here
 * over DuckDB, the columns read by name.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ADrillThroughOverAVirtualCubeKeepsTheBaseCubesFieldsTest {

    private static final String DRILL = "DRILLTHROUGH SELECT {[Measures].[Unit Sales]} ON COLUMNS"
            + " FROM [Warehouse and Sales] WHERE ([Gender].[F], [Time].[1997].[Q1].[1])"
            + " RETURN [Gender].[Gender], [Measures].[Unit Sales], [Measures].[Warehouse Sales], [Time].[Year],"
            + " [Warehouse].[Country]";

    private static List<Map<String, Object>> rows(Context<?> context, String mdx) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (ResultSet rs = context.getConnectionWithDefaultRole().createStatement().executeQuery(mdx,
                Optional.empty(), null)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next() && rows.size() < 20) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int c = 1; c <= columns; c++) {
                    row.put(rs.getMetaData().getColumnLabel(c), rs.getObject(c));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    @Test
    void aFieldOfAHierarchyTheBaseCubeHasCarriesItsValue(Context<?> context) throws SQLException {
        List<Map<String, Object>> rows = rows(context, DRILL);

        assertThat(rows).isNotEmpty();
        assertThat(rows.get(0)).containsOnlyKeys("Gender", "Unit Sales", "Warehouse Sales", "Year", "Country");
        for (Map<String, Object> row : rows) {
            assertThat(row.get("Gender")).as("Gender is a hierarchy of Sales").isEqualTo("F");
            assertThat(String.valueOf(row.get("Year"))).as("Time is a hierarchy of Sales").isEqualTo("1997");
            assertThat(row.get("Unit Sales")).isNotNull();
            assertThat(row.get("Warehouse Sales")).as("a measure of Warehouse, not of Sales").isNull();
            assertThat(row.get("Country")).as("Warehouse is no hierarchy of Sales").isNull();
        }
    }
}
