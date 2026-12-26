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

import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.jdbc.datasource.testkit.api.DatabaseProvider;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A role-playing dimension per measure group: one table of days reached twice from one fact table --
 * an order, a ship and a due date in every fact group -- and once from another. The cube names no fact table; each
 * usage of the day table is aliased once for the cube, and each group's star reaches it under that alias.
 *
 * <pre>
 * weekdays(id, name)                 1 Mon, 2 Tue, 3 Wed
 * orders(order_day, ship_day, amount)   (1,2,10) (1,3,20) (2,3,5)
 * returns(ret_day, qty)                  (3,4) (2,1)
 * Shop (Order Date, Ship Date -- both "Day"), no fact table of its own
 *   group Orders  over orders  (Order Date by order_day, Ship Date by ship_day): Amount
 *   group Returns over returns (Ship Date by ret_day): Qty
 * </pre>
 */
class ARolePlayingDimensionPerGroupTest {

    private static TestContext context;
    private static Connection connection;

    @BeforeAll
    static void open() throws Exception {
        ActiveDatabase db = DatabaseProvider.selected().activate("ARolePlayingDimensionPerGroup");
        try (java.sql.Connection jdbc = db.dataSource().getConnection();
                Statement sql = jdbc.createStatement()) {
            sql.execute("create table weekdays (id integer, name varchar(10))");
            sql.execute("create table orders (order_day integer, ship_day integer, amount decimal(10,2))");
            sql.execute("create table returns (ret_day integer, qty integer)");
            sql.execute("insert into weekdays values (1, 'Mon'), (2, 'Tue'), (3, 'Wed')");
            sql.execute("insert into orders values (1, 2, 10), (1, 3, 20), (2, 3, 5)");
            sql.execute("insert into returns values (3, 4), (2, 1)");
        }
        context = new TestContext(db.connectionPool(), db.dialect(), CatalogDescriptionSupplier.of(shop()));
        connection = context.getConnectionWithDefaultRole();
    }

    @AfterAll
    static void close() throws Exception {
        context.deactivate(Map.of());
    }

    private static CatalogDef shop() {
        DatabaseSchemaDef schema = DatabaseSchemaDef.build(null, s -> s
                .table("weekdays", t -> t.column("id", ValueKind.INTEGER).column("name", ValueKind.STRING))
                .table("orders", t -> t.column("order_day", ValueKind.INTEGER).column("ship_day", ValueKind.INTEGER)
                        .column("amount", ValueKind.NUMERIC))
                .table("returns", t -> t.column("ret_day", ValueKind.INTEGER).column("qty", ValueKind.INTEGER)));
        TableDef day = schema.table("weekdays").orElseThrow();
        TableDef orders = schema.table("orders").orElseThrow();
        TableDef returns = schema.table("returns").orElseThrow();
        return Olap.catalog("Shop").schema(schema)
                .dimension("Day", d -> d.hierarchy("Days", h -> h.allMember("All Days")
                        .rows(RelationalSource.Table.of(day), day.columnNamed("id"))
                        .level("Day", l -> l.columns(LevelColumns.of(
                                day.columnNamed("id"), day.columnNamed("name"), null, List.of(), null)))))
                .cube("Shop", c -> c.dimension("Order Date", "Day").dimension("Ship Date", "Day")
                        .measureGroup("Orders", g -> g.facts(RelationalSource.Table.of(orders))
                                .dimensionBy("Order Date", orders.columnNamed("order_day"))
                                .dimensionBy("Ship Date", orders.columnNamed("ship_day")))
                        .measureGroup("Returns", g -> g.facts(RelationalSource.Table.of(returns))
                                .dimensionBy("Ship Date", returns.columnNamed("ret_day")))
                        .measure("Orders", "Amount", m -> m.column(orders.columnNamed("amount")))
                        .measure("Returns", "Qty", m -> m.column(returns.columnNamed("qty"))))
                .build();
    }

    /** The rows of a query as "row member=value" per column, members of a tuple joined by "/". */
    private static List<String> rows(String mdx) {
        Result result = connection.execute(connection.parseQuery(mdx));
        List<String> lines = new ArrayList<>();
        List<Position> columns = result.getAxes()[0].getPositions();
        List<Position> rows = result.getAxes()[1].getPositions();
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder(String.join("/",
                    rows.get(r).stream().map(m -> m.getName()).toList()));
            for (int c = 0; c < columns.size(); c++) {
                Object value = result.getCell(new int[] { c, r }).getValue();
                line.append(' ').append(columns.get(c).get(0).getName()).append('=')
                        .append(value instanceof Number n ? (Object) n.longValue() : value);
            }
            lines.add(line.toString());
        }
        return lines;
    }

    /** Each usage of the day table splits the orders by its own column of the fact table. */
    @Test
    void eachUsageSplitsByItsOwnColumn() {
        assertThat(rows("SELECT {[Measures].[Amount]} ON 0, [Order Date].[Days].[Day].Members ON 1 FROM [Shop]"))
                .containsExactly("Mon Amount=30", "Tue Amount=5", "Wed Amount=null");
        assertThat(rows("SELECT {[Measures].[Amount]} ON 0, [Ship Date].[Days].[Day].Members ON 1 FROM [Shop]"))
                .containsExactly("Mon Amount=null", "Tue Amount=10", "Wed Amount=25");
    }

    /** Both usages in one cell request: the two aliases of the day table in one star. */
    @Test
    void bothUsagesTogetherSplitTheOrdersByBoth() {
        assertThat(rows("SELECT {[Measures].[Amount]} ON 0,"
                + " NON EMPTY [Order Date].[Days].[Day].Members * [Ship Date].[Days].[Day].Members ON 1 FROM [Shop]"))
                .containsExactly("Mon/Tue Amount=10", "Mon/Wed Amount=20", "Tue/Wed Amount=5");
    }

    /** Ship Date is reached from both fact tables, each by its own column; NON EMPTY keeps the days of either. */
    @Test
    void aUsageReachedFromTwoFactTablesReadsEachByItsColumn() {
        assertThat(rows("SELECT {[Measures].[Amount], [Measures].[Qty]} ON 0,"
                + " NON EMPTY [Ship Date].[Days].[Day].Members ON 1 FROM [Shop]"))
                .containsExactly("Tue Amount=10 Qty=1", "Wed Amount=25 Qty=4");
    }
}
