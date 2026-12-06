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
package org.eclipse.daanse.rolap.star;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Axis;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.connector.mapping.MappingConnector;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A context that serves a catalog description instead of a mapping binds its catalog from the description, with the
 * tree the common binder builds, and answers as the context that serves the mapping the description was made from:
 * the same positions and the same cell values over FoodMart.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ADescribedCatalogAnswersAsItsMappingTest {

    private static final List<String> QUERIES = List.of(
            "SELECT {[Measures].[Unit Sales], [Measures].[Store Sales]} ON 0, [Gender].[Gender].Members ON 1 FROM [Sales]",
            "SELECT [Time].[Time].[Year].Members ON 0, [Store].[Store].[Store Country].Members ON 1 FROM [Sales]"
                    + " WHERE [Measures].[Unit Sales]",
            "WITH MEMBER [Measures].[Margin] AS [Measures].[Store Sales] - [Measures].[Store Cost]"
                    + " SELECT {[Measures].[Margin]} ON 0, [Product].[Product].[Product Family].Members ON 1 FROM [Sales]",
            "SELECT NON EMPTY CrossJoin([Product].[Product].[Product Family].Members,"
                    + " [Marital Status].[Marital Status].Members) ON 1, {[Measures].[Sales Count]} ON 0 FROM [Sales]"
                    + " WHERE [Time].[Time].[1997].[Q1]",
            "SELECT {[Measures].[Warehouse Sales]} ON 0, [Warehouse].[Warehouse].[Country].Members ON 1"
                    + " FROM [Warehouse]");

    @Test
    void theDescriptionOfFoodMartAnswersAsItsMapping(Context<?> context) throws Exception {
        RolapContext mapped = (RolapContext) context;
        CatalogDef description = new MappingConnector(mapped.getCatalogMapping()).catalog();
        TestContext described = new TestContext(mapped.getConnectionPool(), mapped.getDialect(),
                CatalogDescriptionSupplier.of(description));
        try {
            assertThat(described.getCatalogMapping()).isNull();
            assertThat(described.getName()).isEqualTo(context.getName());
            Connection byMapping = context.getConnectionWithDefaultRole();
            Connection byDescription = described.getConnectionWithDefaultRole();
            for (String mdx : QUERIES) {
                assertThat(answer(byDescription, mdx)).as(mdx).isEqualTo(answer(byMapping, mdx));
            }
        } finally {
            described.deactivate(Map.of());
        }
    }

    /** The positions of every axis by unique name, then every cell's value, row by row. */
    private static List<String> answer(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        List<String> rows = new ArrayList<>();
        Axis[] axes = result.getAxes();
        for (int a = 0; a < axes.length; a++) {
            for (Position position : axes[a].getPositions()) {
                rows.add("axis " + a + ": " + position.stream().map(Member::getUniqueName).toList());
            }
        }
        int columns = axes[0].getPositions().size();
        int lines = axes.length > 1 ? axes[1].getPositions().size() : 1;
        for (int line = 0; line < lines; line++) {
            for (int column = 0; column < columns; column++) {
                int[] coordinates = axes.length > 1 ? new int[] {column, line} : new int[] {column};
                rows.add("cell " + column + "," + line + ": " + result.getCell(coordinates).getValue());
            }
        }
        return rows;
    }
}
