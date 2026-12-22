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
package org.eclipse.daanse.rolap.itests.worlds.eval.calculated;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Cube Sales with a Geo hierarchy of Country, State and City over six places and the measure Amount (Jena 30, Erfurt
 * 40). A calculated member of the Geo hierarchy defined as the sum of the members Jena and Erfurt can stand alone in
 * the slicer, and it can stand in a slicer tuple of one member, written with parentheses; in both forms every cell
 * reads its value, 70.
 */
class ACalculatedMemberInTheSlicerTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A calculated member of Jena and Erfurt as slicer gives every cell 70. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void alone(Art art) throws Exception {
        String shortQuestion = "Amount of Jena plus Erfurt";
        String longQuestion = """
                Define a place named Jena and Erfurt: Jena plus Erfurt. For Jena and Erfurt, show the Amount.
                """;
        String typedQuestion = "jena + erfurt amount";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Jena and Erfurt] AS
                        [Geo].[Geo].[Germany].[Thuringia].[Jena] + [Geo].[Geo].[Germany].[Thuringia].[Erfurt]
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Jena and Erfurt]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(70.0);
    }

    /** The same member in a tuple of one in the slicer gives 70 as well. */
    @NoQuestion("checks a calculated place in the slicer written as a pair of one")
    @ParameterizedTest
    @EnumSource(Art.class)
    void inATupleOfOne(Art art) throws Exception {
        String with = "WITH MEMBER [Geo].[Geo].[Jena and Erfurt] AS [Geo].[Geo].[Germany].[Thuringia].[Jena] +"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]";
        assertThat(SmallWorld.number(ask(art, with + " SELECT {[Measures].[Amount]} ON 0 FROM [Sales]"
                + " WHERE ([Geo].[Geo].[Jena and Erfurt])"), 0)).isEqualTo(70.0);
    }
}
