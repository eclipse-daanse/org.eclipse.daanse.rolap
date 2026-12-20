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

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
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
 * A cube over two fact tables, described rather than mapped -- the mapping cannot say it: one cube
 * "Trade", a measure group per FoodMart fact table, each group reading its own table and reaching Store by its own
 * foreign key. It answers what FoodMart's two cubes over those tables answer, and what the virtual cube over them
 * answers where both groups meet.
 *
 * <pre>
 * Trade (Store, Promotion, Promotion Id), no fact table of its own
 *   group Sales     over sales_fact_1997     (Store, Promotion, Promotion Id): Unit Sales
 *   group Warehouse over inventory_fact_1997 (Store by its store_id): Warehouse Sales -- Promotion empty, not standing
 * Promotion Id lies in sales_fact_1997 itself: a degenerate dimension of the Sales group
 * </pre>
 */
@RolapContextTest(FoodmartTestInstance.class)
class ACubeOverTwoFactTablesTest {

    private static CatalogDef trade() {
        DatabaseSchemaDef foodmart = DatabaseSchemaDef.build(null, s -> s
                .table("sales_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("promotion_id", ValueKind.INTEGER).column("unit_sales", ValueKind.NUMERIC))
                .table("inventory_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("warehouse_sales", ValueKind.NUMERIC))
                .table("store", t -> t.column("store_id", ValueKind.INTEGER).column("store_country", ValueKind.STRING))
                .table("promotion", t -> t.column("promotion_id", ValueKind.INTEGER)
                        .column("media_type", ValueKind.STRING)));
        TableDef sales = foodmart.table("sales_fact_1997").orElseThrow();
        TableDef inventory = foodmart.table("inventory_fact_1997").orElseThrow();
        TableDef store = foodmart.table("store").orElseThrow();
        TableDef promotion = foodmart.table("promotion").orElseThrow();
        return Olap.catalog("Trade").schema(foodmart).cube("Trade", c -> c
                .dimension("Store", d -> d.hierarchy(h -> h.allMember("All Stores")
                        .rows(RelationalSource.Table.of(store), store.columnNamed("store_id"))
                        .level("Store Country", l -> l.column(store.columnNamed("store_country")))))
                .join("Store", UsageJoin.by(sales.columnNamed("store_id")))
                .dimension("Promotion", d -> d.hierarchy(h -> h.allMember("All Media")
                        .rows(RelationalSource.Table.of(promotion), promotion.columnNamed("promotion_id"))
                        .level("Media Type", l -> l.column(promotion.columnNamed("media_type")))))
                .join("Promotion", UsageJoin.by(sales.columnNamed("promotion_id")))
                .dimension("Promotion Id", d -> d.hierarchy(h -> h.allMember("All Promotion Ids")
                        .rows(RelationalSource.Table.of(sales), null)
                        .level("Promotion Id", l -> l.column(sales.columnNamed("promotion_id")))))
                .measureGroup("Sales", g -> g.facts(RelationalSource.Table.of(sales)))
                .measureGroup("Warehouse", g -> g.facts(RelationalSource.Table.of(inventory))
                        .dimensionBy("Store", inventory.columnNamed("store_id")).ignoreUnrelatedDimensions(false))
                .measure("Sales", "Unit Sales", m -> m.column(sales.columnNamed("unit_sales")))
                .measure("Warehouse", "Warehouse Sales", m -> m.column(inventory.columnNamed("warehouse_sales"))))
                .build();
    }

    private static <T> T overTrade(Context<?> foodmart, Function<Connection, T> work) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        TestContext trade = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(trade()));
        try {
            return work.apply(trade.getConnectionWithDefaultRole());
        } finally {
            trade.deactivate(Map.of());
        }
    }

    /** The rows of a query as "row member=value" per column, the raw value, so that formats play no part. */
    private static List<String> rows(Connection connection, String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        List<String> lines = new ArrayList<>();
        List<Position> columns = result.getAxes()[0].getPositions();
        List<Position> rows = result.getAxes()[1].getPositions();
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder(rows.get(r).get(0).getName());
            for (int c = 0; c < columns.size(); c++) {
                Object value = result.getCell(new int[] { c, r }).getValue();
                line.append(' ').append(columns.get(c).get(0).getName()).append('=')
                        .append(value instanceof Number n ? Math.round(n.doubleValue() * 100) / 100.0 : value);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    private static Cell onlyCell(Connection connection, String mdx) {
        return connection.execute(connection.parseQuery(mdx)).getCell(new int[] { 0 });
    }

    /** Each group answers from its own table what FoodMart's cube over that table answers. */
    @Test
    void eachGroupAnswersWhatTheCubeOverItsTableAnswers(Context<?> foodmart) throws Exception {
        Connection connection = foodmart.getConnectionWithDefaultRole();
        List<String> sales = rows(connection, "SELECT {[Measures].[Unit Sales]} ON 0,"
                + " [Store].[Store].[Store Country].Members ON 1 FROM [Sales]");
        List<String> warehouse = rows(connection, "SELECT {[Measures].[Warehouse Sales]} ON 0,"
                + " [Store].[Store].[Store Country].Members ON 1 FROM [Warehouse]");

        List<String> tradeSales = overTrade(foodmart, trade -> rows(trade, "SELECT {[Measures].[Unit Sales]} ON 0,"
                + " [Store].[Store].[Store Country].Members ON 1 FROM [Trade]"));
        List<String> tradeWarehouse = overTrade(foodmart, trade -> rows(trade,
                "SELECT {[Measures].[Warehouse Sales]} ON 0, [Store].[Store].[Store Country].Members ON 1"
                        + " FROM [Trade]"));

        assertThat(tradeSales).isEqualTo(sales);
        assertThat(tradeWarehouse).isEqualTo(warehouse);
    }

    /** NON EMPTY over both groups keeps a country where either table has a row, as the virtual cube over both. */
    @Test
    void nonEmptyKeepsTheRowsOfBothTables(Context<?> foodmart) throws Exception {
        List<String> both = rows(foodmart.getConnectionWithDefaultRole(),
                "SELECT {[Measures].[Unit Sales], [Measures].[Warehouse Sales]} ON 0,"
                        + " NON EMPTY [Store].[Store].[Store Country].Members ON 1 FROM [Warehouse and Sales]");

        List<String> trade = overTrade(foodmart, context -> rows(context,
                "SELECT {[Measures].[Unit Sales], [Measures].[Warehouse Sales]} ON 0,"
                        + " NON EMPTY [Store].[Store].[Store Country].Members ON 1 FROM [Trade]"));

        assertThat(trade).isEqualTo(both);
    }

    /**
     * Promotion lies only in the sales table: a Warehouse Sales cell at a medium is empty, as the group says, and
     * ValidMeasure reads the whole of the warehouse table there.
     */
    @Test
    void aDimensionTheGroupDoesNotReachIsEmptyButValidMeasureReadsTheWhole(Context<?> foodmart) throws Exception {
        List<String> answer = overTrade(foodmart, trade -> rows(trade,
                "WITH MEMBER [Measures].[Valid] AS 'ValidMeasure([Measures].[Warehouse Sales])'"
                        + " SELECT {[Measures].[Warehouse Sales], [Measures].[Valid]} ON 0,"
                        + " {[Promotion].[Promotion].[All Media], [Promotion].[Promotion].[Media Type].[TV]} ON 1"
                        + " FROM [Trade]"));
        double total = ((Number) onlyCell(foodmart.getConnectionWithDefaultRole(),
                "SELECT {[Measures].[Warehouse Sales]} ON 0 FROM [Warehouse]").getValue()).doubleValue();
        double rounded = Math.round(total * 100) / 100.0;

        assertThat(answer).containsExactly(
                "All Media Warehouse Sales=" + rounded + " Valid=" + rounded,
                "TV Warehouse Sales=null Valid=" + rounded);
    }

    /**
     * A dimension in the sales table itself reads its members from there and splits the Sales group's cells with no
     * join: as many members as distinct keys in the table, adding up to the whole; the Warehouse group does not vary by
     * it and is empty there, as it says.
     */
    @Test
    void aDimensionInTheFactTableOfAGroupSplitsItsCells(Context<?> foodmart) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        long distinctKeys;
        try (java.sql.Connection jdbc = over.getConnectionPool().getConnection();
                ResultSet rows = jdbc.createStatement()
                        .executeQuery("select count(distinct promotion_id) from sales_fact_1997")) {
            rows.next();
            distinctKeys = rows.getLong(1);
        }
        List<String> byId = overTrade(foodmart, trade -> rows(trade,
                "SELECT {[Measures].[Unit Sales], [Measures].[Warehouse Sales]} ON 0,"
                        + " NON EMPTY [Promotion Id].[Promotion Id].[Promotion Id].Members ON 1 FROM [Trade]"));
        List<String> total = overTrade(foodmart, trade -> rows(trade, "SELECT {[Measures].[Unit Sales]} ON 0,"
                + " {[Promotion Id].[Promotion Id].[All Promotion Ids]} ON 1 FROM [Trade]"));

        assertThat(byId).hasSize((int) distinctKeys).allMatch(line -> line.endsWith(" Warehouse Sales=null"));
        double sum = byId.stream().mapToDouble(line -> Double.parseDouble(
                line.substring(line.indexOf("Unit Sales=") + 11, line.indexOf(" Warehouse Sales")))).sum();
        assertThat(Math.round(sum * 100) / 100.0)
                .isEqualTo(Double.parseDouble(total.getFirst().substring(total.getFirst().indexOf('=') + 1)));
    }

    /** The rows behind a cell are those of its group's table: as many as behind the cube over that table. */
    @Test
    void aDrillThroughCountsTheRowsOfTheGroupsTable(Context<?> foodmart) throws Exception {
        Connection connection = foodmart.getConnectionWithDefaultRole();
        int sales = onlyCell(connection, "SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales]").getDrillThroughCount();
        int warehouse = onlyCell(connection, "SELECT {[Measures].[Warehouse Sales]} ON 0 FROM [Warehouse]")
                .getDrillThroughCount();

        List<Integer> counts = overTrade(foodmart, trade -> List.of(
                onlyCell(trade, "SELECT {[Measures].[Unit Sales]} ON 0 FROM [Trade]").getDrillThroughCount(),
                onlyCell(trade, "SELECT {[Measures].[Warehouse Sales]} ON 0 FROM [Trade]").getDrillThroughCount()));

        assertThat(counts).containsExactly(sales, warehouse);
    }
}
