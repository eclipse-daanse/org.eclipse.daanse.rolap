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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.HierarchyRows;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.SqlExpressionColumnDef;
import org.eclipse.daanse.olap.metadata.relational.SqlStatement;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.rolap.core.internal.BasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A cube in the shape a data source view gives it: a measure group over a query of the catalog's own (a named query),
 * a dimension over two tables (a snowflake), a dimension over that same query, and member names from an expression
 * written for every database. Each of them failed to bind: the group's star took the snowflake's own aliases for new
 * ones (two equal joins never compared equal), the level over the query lost its alias, and an expression that names
 * no dialect had no text for any database.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AGroupOverAQueryReadsASnowflakeTest {

    private static final RelationalSource SALES = new RelationalSource.SqlSelect("sales_q",
            List.of(SqlStatement.of("select * from sales_fact_1997")));

    private static CatalogDef shaped() {
        DatabaseSchemaDef foodmart = DatabaseSchemaDef.build(null, s -> s
                .table("product", t -> t.column("product_id", ValueKind.INTEGER)
                        .column("product_class_id", ValueKind.INTEGER))
                .table("product_class", t -> t.column("product_class_id", ValueKind.INTEGER)
                        .column("product_family", ValueKind.STRING))
                .view("sales_q", t -> t.column("product_id", ValueKind.INTEGER)
                        .column("promotion_id", ValueKind.INTEGER).column("unit_sales", ValueKind.NUMERIC)));
        TableDef product = foodmart.table("product").orElseThrow();
        TableDef productClass = foodmart.table("product_class").orElseThrow();
        TableDef sales = foodmart.table("sales_q").orElseThrow();
        RelationalSource products = new RelationalSource.Join(
                new RelationalSource.Element("product", product.columnNamed("product_class_id"),
                        RelationalSource.Table.of(product)),
                new RelationalSource.Element(null, productClass.columnNamed("product_class_id"),
                        RelationalSource.Table.of(productClass)));
        return Olap.catalog("Shaped").schema(foodmart).cube("Shaped", c -> c
                .dimension("Product", d -> d.hierarchy(h -> h.allMember("All Products")
                        .rows(new HierarchyRows(products, product.columnNamed("product_id"), "product"))
                        .level("Product Family", l -> l.column(productClass.columnNamed("product_family")))))
                .dimension("Promotion Id", d -> d.hierarchy(h -> h.allMember("All Promotions")
                        .rows(SALES, null)
                        .level("Promotion Id", l -> l.columns(LevelColumns.of(sales.columnNamed("promotion_id"),
                                new SqlExpressionColumnDef("promotion_name", ValueKind.STRING,
                                        List.of(SqlStatement.of("'P' || CAST(promotion_id AS VARCHAR)"))),
                                null, List.of(), null)))))
                .measureGroup("Sales", g -> g.facts(SALES).dimensionBy("Product", sales.columnNamed("product_id"))
                        .dimension("Promotion Id"))
                .measure("Sales", "Unit Sales", m -> m.column(sales.columnNamed("unit_sales"))))
                .build();
    }

    private static <T> T overShaped(Context<?> foodmart, Function<Connection, T> work) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        TestContext shaped = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(shaped()));
        try {
            return work.apply(shaped.getConnectionWithDefaultRole());
        } finally {
            shaped.deactivate(Map.of());
        }
    }

    /** Each row as its member's name and its one cell's value, rounded to cents. */
    private static List<List<Object>> rows(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        List<List<Object>> rows = new ArrayList<>();
        List<Position> positions = result.getAxes()[1].getPositions();
        for (int r = 0; r < positions.size(); r++) {
            Object value = result.getCell(new int[] { 0, r }).getValue();
            rows.add(List.of(positions.get(r).get(0).getName(),
                    value instanceof Number n ? Math.round(n.doubleValue() * 100) / 100.0 : String.valueOf(value)));
        }
        return rows;
    }

    @Test
    void theSnowflakeAnswersWhatFoodMartAnswers(Context<?> foodmart) throws Exception {
        List<List<Object>> sales = rows(foodmart.getConnectionWithDefaultRole(), "SELECT {[Measures].[Unit Sales]}"
                + " ON 0, [Product].[Product].[Product Family].Members ON 1 FROM [Sales]");
        List<List<Object>> shaped = overShaped(foodmart, connection -> rows(connection,
                "SELECT {[Measures].[Unit Sales]} ON 0, [Product].[Product].[Product Family].Members ON 1"
                        + " FROM [Shaped]"));
        assertThat(shaped).isEqualTo(sales).hasSize(3);
    }

    @Test
    void theDimensionOverTheQueryIsNamedByItsExpression(Context<?> foodmart) throws Exception {
        List<List<Object>> promotions = overShaped(foodmart, connection -> rows(connection,
                "SELECT {[Measures].[Unit Sales]} ON 0, [Promotion Id].[Promotion Id].[Promotion Id].Members ON 1"
                        + " FROM [Shaped]"));
        assertThat(promotions).isNotEmpty().allSatisfy(row -> assertThat((String) row.get(0)).startsWith("P"));
        assertThat(promotions.stream().mapToDouble(row -> (Double) row.get(1)).sum()).isEqualTo(266773.0);
    }
}
