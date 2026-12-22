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
package org.eclipse.daanse.rolap.itests.worlds.eval.aggregate;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A calculated member that aggregates a range, the descendants of a member or every leaf but one picks exactly those
 * cells as slicer: Erfurt to Weimar (the cities stand by name) 75, Germany's cities 155, every city but Munich 235.
 */
class ACalculatedSlicerOfAnAggregateTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A slicer member aggregating the range Erfurt to Weimar gives 75. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aRange(Art art) throws Exception {
        String shortQuestion = "Amount of the cities from Erfurt to Weimar";
        String longQuestion = """
                Define a place named X that combines the cities from Erfurt to Weimar, both included. For X, show the
                Amount.
                """;
        String typedQuestion = "amount erfurt to weimar";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[X] AS
                        Aggregate([Geo].[Geo].[Germany].[Thuringia].[Erfurt] :
                                  [Geo].[Geo].[Germany].[Thuringia].[Weimar])
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[X]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(75.0);
    }

    /** A slicer member aggregating the cities below Germany gives 155. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theDescendants(Art art) throws Exception {
        String shortQuestion = "Amount of the cities of Germany combined";
        String longQuestion = """
                Define a place named X that combines the cities of Germany. For X, show the Amount.
                """;
        String typedQuestion = "total amount german cities";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[X] AS
                        Aggregate(Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]))
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[X]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(155.0);
    }

    /** A slicer member aggregating every city except Munich gives 235. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyLeafButOne(Art art) throws Exception {
        String shortQuestion = "Amount of every city but Munich";
        String longQuestion = """
                Define a place named X that combines every city without Munich. For X, show the Amount.
                """;
        String typedQuestion = "all cities except munich, amount";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[X] AS
                        Aggregate(Except([Geo].[Geo].[City].Members, {[Geo].[Geo].[Germany].[Bavaria].[Munich]}))
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[X]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(235.0);
    }
}
