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
package org.eclipse.daanse.rolap.itests.worlds.eval.context;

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
 * CurrentMember is the member of the row's tuple, else the slicer's, else the default one, and inside Filter the
 * element at hand: Jena on the row, Erfurt in the slicer, the all member without either, Erfurt where Filter asks.
 */
@NoQuestion("checks the context of a formula")
class WhoIsTheCurrentMemberTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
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
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** CurrentMember is the row's member (Jena), else the slicer's (Erfurt), else the default one (All
     * Geo), and inside Filter the element at hand, so a filter for the name Erfurt keeps Erfurt. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void rowSlicerDefaultAndFilter(Art art) throws Exception {
        String who = "WITH MEMBER [Measures].[Who] AS [Geo].[Geo].CurrentMember.Name";
        assertThat(SmallWorld.value(ask(art, who + " SELECT {[Measures].[Who]} ON 0,"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena]} ON 1 FROM [Sales]"), 0, 0))
                .isEqualTo("Jena");
        assertThat(SmallWorld.value(ask(art, who + " SELECT {[Measures].[Who]} ON 0 FROM [Sales] WHERE"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]"), 0))
                .isEqualTo("Erfurt");
        assertThat(SmallWorld.value(ask(art, who + " SELECT {[Measures].[Who]} ON 0 FROM [Sales]"), 0))
                .isEqualTo("All Geo");
        assertThat(SmallWorld.names(ask(art, "SELECT {} ON 0,"
                + " Filter({[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},"
                + " [Geo].[Geo].CurrentMember.Name = \"Erfurt\") ON 1 FROM [Sales]"), 1)).containsExactly("Erfurt");
    }
}
