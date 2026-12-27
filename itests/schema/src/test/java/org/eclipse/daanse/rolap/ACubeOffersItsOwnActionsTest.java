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

import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.action.TargetedActions;
import org.eclipse.daanse.olap.action.TargetedActions.Coordinate;
import org.eclipse.daanse.olap.action.TargetedActions.Offer;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.metadata.CatalogDescriptionSupplier;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.ActionDef;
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
 * A cube's own actions in a relational catalog: the same evaluation computes caption, content and condition over
 * FoodMart, the member in the slicer read through SQL, and an action on two levels is offered on a member of either. The
 * mapping has no such actions; the description carries them.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ACubeOffersItsOwnActionsTest {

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
                .measure("Unit Sales", m -> m.column(sales.columnNamed("unit_sales")))
                .standardAction("State Map", a -> a.on(ActionDef.TargetType.LEVEL_MEMBERS,
                        "[Store].[Store].[Store State]")
                        .url("\"http://maps/?q=\" + [Store].[Store].CurrentMember.Name + \",\""
                                + " + [Store].[Store].CurrentMember.Parent.Name")
                        .captionMdx("\"Map of \" + [Store].[Store].CurrentMember.Name"))
                .standardAction("Big States", a -> a.on(ActionDef.TargetType.LEVEL_MEMBERS,
                        "[Store].[Store].[Store State]")
                        .when("[Measures].[Unit Sales] > 100000").url("\"http://big/\""))
                .standardAction("Places", a -> a.on(ActionDef.TargetType.LEVEL_MEMBERS,
                        "[Store].[Store].[Store Country]", "[Store].[Store].[Store State]")
                        .url("\"http://places/\" + [Store].[Store].CurrentMember.Name")))
                .build();
    }

    private static List<Offer> offered(Connection connection, String state) {
        Cube cube = connection.getCatalog().lookupCube("Shop").orElseThrow();
        return TargetedActions.offeredOn(connection, cube, Coordinate.MEMBER, "[Store].[Store].[USA].[" + state + "]");
    }

    /** Oregon sold 67 659 units in 1997, Washington 124 366 (FoodMart). */
    @Test
    void aStateIsOfferedItsMapAndOnlyABigOneTheOther(Context<?> foodmart) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        TestContext shop = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(shop()));
        try {
            Connection connection = shop.getConnectionWithDefaultRole();
            List<Offer> oregon = offered(connection, "OR");
            assertThat(oregon).extracting(o -> o.action().getName()).containsExactly("State Map", "Places");
            assertThat(oregon.get(0).caption()).isEqualTo("Map of OR");
            assertThat(oregon.get(0).content()).isEqualTo("http://maps/?q=OR,USA");
            assertThat(offered(connection, "WA")).extracting(o -> o.action().getName())
                    .containsExactly("State Map", "Big States", "Places");
            // an action on two levels is offered on a member of either (SSAS AttributeMembers spelled out)
            Cube cube = connection.getCatalog().lookupCube("Shop").orElseThrow();
            List<Offer> usa = TargetedActions.offeredOn(connection, cube, Coordinate.MEMBER, "[Store].[Store].[USA]");
            assertThat(usa).extracting(o -> o.action().getName()).containsExactly("Places");
            assertThat(usa.get(0).content()).isEqualTo("http://places/USA");
        } finally {
            shop.deactivate(Map.of());
        }
    }
}
