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
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.daanse.olap.api.monitor.event.SqlStatementStartEvent;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.AggregationTableDef;
import org.eclipse.daanse.olap.metadata.relational.CubeFacts;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.rolap.core.internal.BasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * An aggregate table of a measure group over a fact table of its own (Mondrian 4 keeps aggregate
 * tables per measure group): the Sales group of a cube over two fact tables names agg_c_14_sales_fact_1997, which keeps
 * sales_fact_1997's store and promotion keys; a query by store country reads it, and answers what FoodMart's Sales
 * cube answers from the fact table.
 *
 * <pre>
 * Trade (Store, Promotion), no fact table of its own
 *   group Sales     over sales_fact_1997, aggregate table agg_c_14_sales_fact_1997 (store_id, promotion_id): Unit Sales
 *   group Warehouse over inventory_fact_1997 (Store by its store_id): Warehouse Sales
 * </pre>
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnAggregateTableOfAMeasureGroupTest {

    private static CatalogDef trade() {
        DatabaseSchemaDef foodmart = DatabaseSchemaDef.build(null, s -> s
                .table("sales_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("promotion_id", ValueKind.INTEGER).column("unit_sales", ValueKind.NUMERIC))
                .table("inventory_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("warehouse_sales", ValueKind.NUMERIC))
                .table("agg_c_14_sales_fact_1997", t -> t.column("product_id", ValueKind.INTEGER)
                        .column("customer_id", ValueKind.INTEGER).column("store_id", ValueKind.INTEGER)
                        .column("promotion_id", ValueKind.INTEGER).column("month_of_year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("the_year", ValueKind.INTEGER)
                        .column("store_sales", ValueKind.NUMERIC).column("store_cost", ValueKind.NUMERIC)
                        .column("unit_sales", ValueKind.NUMERIC).column("fact_count", ValueKind.INTEGER))
                .table("store", t -> t.column("store_id", ValueKind.INTEGER).column("store_country", ValueKind.STRING))
                .table("promotion", t -> t.column("promotion_id", ValueKind.INTEGER)
                        .column("media_type", ValueKind.STRING)));
        TableDef sales = foodmart.table("sales_fact_1997").orElseThrow();
        TableDef inventory = foodmart.table("inventory_fact_1997").orElseThrow();
        TableDef agg = foodmart.table("agg_c_14_sales_fact_1997").orElseThrow();
        TableDef store = foodmart.table("store").orElseThrow();
        TableDef promotion = foodmart.table("promotion").orElseThrow();
        AggregationTableDef aggC14 = new AggregationTableDef.ByName(agg, null, new AggregationTableDef.Columns(
                agg.columnNamed("fact_count"),
                List.of(agg.columnNamed("product_id"), agg.columnNamed("customer_id"), agg.columnNamed("month_of_year"),
                        agg.columnNamed("quarter"), agg.columnNamed("the_year"), agg.columnNamed("store_sales"),
                        agg.columnNamed("store_cost")),
                List.of(new AggregationTableDef.ForeignKey(sales.columnNamed("store_id"), agg.columnNamed("store_id")),
                        new AggregationTableDef.ForeignKey(sales.columnNamed("promotion_id"),
                                agg.columnNamed("promotion_id"))),
                List.of(new AggregationTableDef.Measure("[Measures].[Unit Sales]", agg.columnNamed("unit_sales"), null)),
                List.of(), List.of()));
        return Olap.catalog("Trade").schema(foodmart).cube("Trade", c -> c
                .dimension("Store", d -> d.hierarchy(h -> h.allMember("All Stores")
                        .rows(RelationalSource.Table.of(store), store.columnNamed("store_id"))
                        .level("Store Country", l -> l.column(store.columnNamed("store_country")))))
                .join("Store", UsageJoin.by(sales.columnNamed("store_id")))
                .dimension("Promotion", d -> d.hierarchy(h -> h.allMember("All Media")
                        .rows(RelationalSource.Table.of(promotion), promotion.columnNamed("promotion_id"))
                        .level("Media Type", l -> l.column(promotion.columnNamed("media_type")))))
                .join("Promotion", UsageJoin.by(sales.columnNamed("promotion_id")))
                .measureGroup("Sales", g -> g.facts(new CubeFacts(RelationalSource.Table.of(sales), List.of(aggC14),
                        List.of(), null)))
                .measureGroup("Warehouse", g -> g.facts(RelationalSource.Table.of(inventory))
                        .dimensionBy("Store", inventory.columnNamed("store_id")))
                .measure("Sales", "Unit Sales", m -> m.column(sales.columnNamed("unit_sales")))
                .measure("Warehouse", "Warehouse Sales", m -> m.column(inventory.columnNamed("warehouse_sales"))))
                .build();
    }

    private static List<String> rows(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        List<String> lines = new ArrayList<>();
        List<Position> rows = result.getAxes()[1].getPositions();
        for (int r = 0; r < rows.size(); r++) {
            Object value = result.getCell(new int[] { 0, r }).getValue();
            lines.add(rows.get(r).get(0).getName() + "="
                    + (value instanceof Number n ? Math.round(n.doubleValue() * 100) / 100.0 : value));
        }
        return lines;
    }

    /** A query by store country reads the group's aggregate table and answers what the fact table answers. */
    @Test
    void aQueryTheAggregateTableAnswersReadsIt(Context<?> foodmart) throws Exception {
        List<String> expected = rows(foodmart.getConnectionWithDefaultRole(), "SELECT {[Measures].[Unit Sales]} ON 0,"
                + " [Store].[Store].[Store Country].Members ON 1 FROM [Sales]");
        BasicContext over = (BasicContext) foodmart;
        List<String> sql = new CopyOnWriteArrayList<>();
        TestContext trade = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(trade())) {
            {
                updateConfiguration(Map.<String, Object>of(ConfigConstants.USE_AGGREGATES, true, ConfigConstants.READ_AGGREGATES, true));
            }
        };
        try {
            trade.addEventListener(event -> {
                if (event instanceof SqlStatementStartEvent start) {
                    sql.add(start.sqlStatementEventCommon().sql());
                }
            });
            List<String> answer = rows(trade.getConnectionWithDefaultRole(), "SELECT {[Measures].[Unit Sales]} ON 0,"
                    + " [Store].[Store].[Store Country].Members ON 1 FROM [Trade]");

            assertThat(answer).isEqualTo(expected);
            assertThat(sql).anyMatch(statement -> statement.contains("agg_c_14_sales_fact_1997")
                    && statement.contains("unit_sales"));
        } finally {
            trade.deactivate(Map.of());
        }
    }
}
