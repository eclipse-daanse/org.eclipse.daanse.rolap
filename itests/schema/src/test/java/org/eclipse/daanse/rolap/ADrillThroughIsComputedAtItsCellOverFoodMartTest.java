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

import org.eclipse.daanse.olap.action.DrillThroughActions;
import org.eclipse.daanse.olap.action.TargetedActions;
import org.eclipse.daanse.olap.action.TargetedActions.Coordinate;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.DataType;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.TargetedAction;
import org.eclipse.daanse.olap.common.Util;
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
 * A drill-through's condition and MDX caption computed at the cell over FoodMart, the values read through SQL, and an
 * action offered on a member of [Measures]. The mapping has no condition at a drill-through; the description carries
 * it.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ADrillThroughIsComputedAtItsCellOverFoodMartTest {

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
                .drillThrough("Big State Rows", a -> a.returns("[Store].[Store].[Store State]")
                        .when("[Measures].[Unit Sales] > 100000")
                        .captionMdx("\"Rows of \" + [Store].[Store].CurrentMember.Name")
                        .invocation(ActionDef.Invocation.ON_OPEN))
                .standardAction("Measure Help", a -> a.on(ActionDef.TargetType.HIERARCHY_MEMBERS, "[Measures]")
                        .url("\"http://help/\" + [Measures].CurrentMember.Name")))
                .build();
    }

    private static Member member(Connection connection, Cube cube, String uniqueName) {
        return (Member) cube.getCatalogReader(connection.getRole()).lookupCompound(cube,
                Util.parseIdentifier(uniqueName), true, DataType.MEMBER);
    }

    /** Oregon sold 67 659 units in 1997, Washington 124 366 (FoodMart). */
    @Test
    void aBigStatesCellIsOfferedTheRowsWithACaptionOfItsOwn(Context<?> foodmart) throws Exception {
        BasicContext over = (BasicContext) foodmart;
        TestContext shop = new TestContext(over.getConnectionPool(), over.getDialect(),
                CatalogDescriptionSupplier.of(shop()));
        try {
            Connection connection = shop.getConnectionWithDefaultRole();
            Cube cube = connection.getCatalog().lookupCube("Shop").orElseThrow();
            Member units = member(connection, cube, "[Measures].[Unit Sales]");

            List<DrillThroughActions.Offer> washington = DrillThroughActions.offeredAt(connection, cube,
                    List.of(units, member(connection, cube, "[Store].[Store].[USA].[WA]")));
            assertThat(washington).extracting(o -> o.action().getName()).containsExactly("Big State Rows");
            assertThat(washington.get(0).caption()).isEqualTo("Rows of WA");
            assertThat(washington.get(0).action().invocation()).isEqualTo(TargetedAction.Invocation.ON_OPEN);
            assertThat(DrillThroughActions.offeredAt(connection, cube,
                    List.of(units, member(connection, cube, "[Store].[Store].[USA].[OR]")))).isEmpty();

            assertThat(TargetedActions.offeredOn(connection, cube, Coordinate.MEMBER, "[Measures].[Unit Sales]"))
                    .extracting(TargetedActions.Offer::content).containsExactly("http://help/Unit Sales");
        } finally {
            shop.deactivate(Map.of());
        }
    }
}
