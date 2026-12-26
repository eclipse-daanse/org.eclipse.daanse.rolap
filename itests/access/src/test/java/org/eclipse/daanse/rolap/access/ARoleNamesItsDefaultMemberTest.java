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
package org.eclipse.daanse.rolap.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.Access;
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
 * A role names where a hierarchy stands for it (SSAS attribute permission DefaultMember) in a relational
 * catalog as well: the FoodMart sales of Oregon, read through a described catalog whose role stands the store
 * hierarchy at [USA].[OR]. The mapping has no such grant; the description carries it.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ARoleNamesItsDefaultMemberTest {

    private static CatalogDef shop() {
        DatabaseSchemaDef foodmart = DatabaseSchemaDef.build(null, s -> s
                .table("sales_fact_1997", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("unit_sales", ValueKind.NUMERIC))
                .table("store", t -> t.column("store_id", ValueKind.INTEGER)
                        .column("store_country", ValueKind.STRING).column("store_state", ValueKind.STRING)));
        TableDef sales = foodmart.table("sales_fact_1997").orElseThrow();
        TableDef store = foodmart.table("store").orElseThrow();
        return Olap.catalog("Shop").schema(foodmart).cube("Shop", c -> c
                .facts(RelationalSource.Table.of(sales))
                .dimension("Store", d -> d.hierarchy(h -> h.allMember("All Stores")
                        .rows(RelationalSource.Table.of(store), store.columnNamed("store_id"))
                        .level("Store Country", l -> l.column(store.columnNamed("store_country")))
                        .level("Store State", l -> l.column(store.columnNamed("store_state")))))
                .join("Store", UsageJoin.by(sales.columnNamed("store_id")))
                .measure("Unit Sales", m -> m.column(sales.columnNamed("unit_sales"))))
                .role("Oregon", r -> r.cube("Shop", Access.Cube.ALL, c -> c
                        .hierarchy("[Store]", Access.Hierarchy.ALL, h -> h.defaultMember("[Store].[Store].[USA].[OR]"))))
                .build();
    }

    private static Object onlyValue(Connection connection, String mdx) {
        return connection.execute(connection.parseQuery(mdx)).getCell(new int[] { 0 }).getValue();
    }

    @Test
    void theRoleStandsAtOregon(Context<?> foodmart) throws Exception {
        Object oregon = onlyValue(foodmart.getConnectionWithDefaultRole(),
                "SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales] WHERE [Store].[Store].[USA].[OR]");
        Object all = onlyValue(foodmart.getConnectionWithDefaultRole(), "SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales]");

        BasicContext over = (BasicContext) foodmart;
        TestContext shop = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(shop()));
        try {
            String query = "SELECT {[Measures].[Unit Sales]} ON 0 FROM [Shop]";
            assertThat(onlyValue(shop.getConnectionWithDefaultRole(), query)).isEqualTo(all);
            assertThat(onlyValue(shop.getConnection(new ConnectionProps(List.of("Oregon"))), query)).isEqualTo(oregon);
        } finally {
            shop.deactivate(Map.of());
        }
    }
}
