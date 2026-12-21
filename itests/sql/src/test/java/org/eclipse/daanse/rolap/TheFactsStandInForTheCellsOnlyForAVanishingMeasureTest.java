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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * NON EMPTY keeps a row whose cell has a value. FoodMart's warehouses have facts only in the USA; a measure that has a
 * value without facts -- a constant, a sum with a constant, CoalesceEmpty -- keeps Canada and Mexico, as SSAS keeps
 * every category for {@code WITH MEMBER F AS 1 ... NON EMPTY Categories}. The native reading joins the fact table and
 * stands in for the cells only for a measure that is empty without facts, as a product of a stored measure is.
 */
@RolapContextTest(FoodmartTestInstance.class)
class TheFactsStandInForTheCellsOnlyForAVanishingMeasureTest {

    private static final List<String> ALL = List.of("Canada", "Mexico", "USA");
    private static final List<String> WITH_FACTS = List.of("USA");

    private static List<String> rows(Connection connection, String formula, String rows) {
        Result result = connection.execute(connection.parseQuery("WITH MEMBER [Measures].[F] AS " + formula
                + " SELECT {[Measures].[F]} ON COLUMNS, NON EMPTY " + rows + " ON ROWS FROM [Warehouse]"));
        return result.getAxes()[1].getPositions().stream().map(position -> position.get(0)).map(Member::getName)
                .toList();
    }

    @Test
    void aRowStaysWhereTheMeasureHasAValue(Context<?> context) {
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("1", ALL);
        expected.put("[Measures].[Units Shipped] + 1", ALL);
        expected.put("CoalesceEmpty([Measures].[Units Shipped], 0)", ALL);
        expected.put("[Measures].[Units Shipped] * 2", WITH_FACTS);
        expected.put("[Measures].[Units Shipped] - [Measures].[Units Ordered]", WITH_FACTS);
        expected.put("[Measures].[Units Shipped]", WITH_FACTS);
        Connection connection = context.getConnectionWithDefaultRole();
        for (Map.Entry<String, List<String>> entry : expected.entrySet()) {
            assertThat(rows(connection, entry.getKey(), "[Warehouse].[Warehouse].[All Warehouses].Children"))
                    .as(entry.getKey()).isEqualTo(entry.getValue());
            assertThat(rows(connection, entry.getKey(),
                    "CrossJoin([Warehouse].[Warehouse].[All Warehouses].Children, {[Store Type].[Store Type].[All Store Types]})"))
                    .as("crossed: " + entry.getKey()).isEqualTo(entry.getValue());
        }
        connection.close();
    }
}
