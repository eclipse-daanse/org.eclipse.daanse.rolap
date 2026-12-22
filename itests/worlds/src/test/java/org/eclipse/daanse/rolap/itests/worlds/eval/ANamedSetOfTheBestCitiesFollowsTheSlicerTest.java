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
package org.eclipse.daanse.rolap.itests.worlds.eval;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A named set built with TopCount is worked out once, in the query's context after the slicer and before the axes:
 * ranked by the current measure, it picks by the amount without a slicer and by the quantity under the quantity.
 *
 * <p>Amount and quantity: Jena 30 and 9, Erfurt 40 and 1, Munich 80 and 2, Los Angeles 160 and 3.
 */
@NoQuestion("checks the measure a list ranks by, taken from the slicer")
class ANamedSetOfTheBestCitiesFollowsTheSlicerTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    static final String SALES = """
            geo_id,amount,quantity
            1,30,9
            2,40,1
            4,80,2
            6,160,3
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("quantity", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Quantity", m -> m.column(sales.columnNamed("quantity"))))
                .build();
    }

    static final String BEST = "WITH SET [Best] AS TopCount([Geo].[Geo].[City].Members, 2, [Measures].CurrentMember) ";

    /** Without a slicer the set of the best two cities ranks by Amount and holds Los Angeles (160) and
     * Munich (80). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutASlicerTheSetRanksByTheAmount(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute(BEST + "SELECT {} ON 0, [Best] ON 1 FROM [Sales]");
            assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich");
        }
    }

    /** Under the slicer Quantity the same set ranks by quantity and holds Jena (9) and Los Angeles (3). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void underTheQuantityTheSetRanksByTheQuantity(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute(BEST + "SELECT {} ON 0, [Best] ON 1 FROM [Sales]"
                    + " WHERE [Measures].[Quantity]");
            assertThat(SmallWorld.names(result, 1)).containsExactly("Jena", "Los Angeles");
        }
    }
}
