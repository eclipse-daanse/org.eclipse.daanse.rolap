/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.daanse.olap.action.DrillThroughActions;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.DrillThroughAction;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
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
 * A drill-through on the cells of one measure group in a relational catalog, as Analysis Services has one per group
 * (MeasureGroupMeasures): a cube over FoodMart's two fact tables,
 * each group with its default action, and a DRILLTHROUGH without a RETURN clause reads the rows of the cell's group in
 * the columns of that group's default. The mapping has no such target; the description carries it.
 *
 * <pre>
 * Trade (Store); group Sales over sales_fact_1997: Unit Sales; group Warehouse over inventory_fact_1997: Warehouse Sales
 * Sales Details      default on Sales       returns Store Country, Unit Sales
 * Warehouse Details  default on Warehouse   returns Warehouse Sales
 * </pre>
 */
@RolapContextTest(FoodmartTestInstance.class)
class ADrillThroughOnTheCellsOfAGroupTest {

    private static CatalogDef trade() {
        DatabaseSchemaDef foodmart = DatabaseSchemaDef.build(null, s -> s
                .table("sales_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("unit_sales", ValueKind.NUMERIC))
                .table("inventory_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("warehouse_sales", ValueKind.NUMERIC))
                .table("store", t -> t.column("store_id", ValueKind.INTEGER).column("store_country", ValueKind.STRING)));
        TableDef sales = foodmart.table("sales_fact_1997").orElseThrow();
        TableDef inventory = foodmart.table("inventory_fact_1997").orElseThrow();
        TableDef store = foodmart.table("store").orElseThrow();
        return Olap.catalog("Trade").schema(foodmart).cube("Trade", c -> c
                .dimension("Store", d -> d.hierarchy(h -> h.allMember("All Stores")
                        .rows(RelationalSource.Table.of(store), store.columnNamed("store_id"))
                        .level("Store Country", l -> l.column(store.columnNamed("store_country")))))
                .join("Store", UsageJoin.by(sales.columnNamed("store_id")))
                .measureGroup("Sales", g -> g.facts(RelationalSource.Table.of(sales)))
                .measureGroup("Warehouse", g -> g.facts(RelationalSource.Table.of(inventory))
                        .dimensionBy("Store", inventory.columnNamed("store_id")))
                .measure("Sales", "Unit Sales", m -> m.column(sales.columnNamed("unit_sales")))
                .measure("Warehouse", "Warehouse Sales", m -> m.column(inventory.columnNamed("warehouse_sales")))
                .drillThrough("Sales Details", a -> a.asDefault().onMeasureGroup("Sales")
                        .returns("[Store].[Store].[Store Country]", "[Measures].[Unit Sales]"))
                .drillThrough("Warehouse Details", a -> a.asDefault().onMeasureGroup("Warehouse")
                        .returns("[Measures].[Warehouse Sales]")))
                .build();
    }

    private static List<String> columns(Connection connection, String mdx) throws Exception {
        try (ResultSet rows = connection.createStatement().executeQuery(connection.parseStatement(mdx),
                Optional.empty(), null)) {
            ResultSetMetaData meta = rows.getMetaData();
            List<String> names = new ArrayList<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                names.add(meta.getColumnLabel(i));
            }
            return names;
        }
    }

    @Test
    void eachGroupsCellsAreOfferedAndDrilledThroughByTheirOwnDefault(Context<?> foodmart) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        TestContext trade = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(trade()));
        try {
            Connection connection = trade.getConnectionWithDefaultRole();
            Cube cube = connection.getCatalog().lookupCube("Trade").orElseThrow();
            for (MeasureGroup group : cube.getMeasureGroups()) {
                assertThat(DrillThroughActions.offeredOn(cube, group.getMeasures().get(0)))
                        .extracting(DrillThroughAction::getName).containsExactly(group.getName() + " Details");
            }

            assertThat(columns(connection, "DRILLTHROUGH MAXROWS 3 SELECT {[Measures].[Unit Sales]} ON 0"
                    + " FROM [Trade] WHERE [Store].[Store].[USA]")).containsExactly("Store Country", "Unit Sales");
            assertThat(columns(connection, "DRILLTHROUGH MAXROWS 3 SELECT {[Measures].[Warehouse Sales]} ON 0"
                    + " FROM [Trade] WHERE [Store].[Store].[USA]")).containsExactly("Warehouse Sales");
        } finally {
            trade.deactivate(Map.of());
        }
    }
}
