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
package org.eclipse.daanse.rolap.itests.worlds.fun.navigation;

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
 * A range a : b gives the members of the level between two members, both included, across parents; Cousin the
 * member at the same position under another ancestor: Erfurt is Thuringia's first city, Munich Bavaria's.
 */
class ARangeAndACousinOfTheCitiesTest {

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

    /** A range a : b takes the members of the level between its ends, both included, across parents: Erfurt to
     * Weimar gives Erfurt, Jena, Weimar; Munich to Jena gives Munich, Erfurt, Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void rangesAlongTheLevel(Art art) throws Exception {
        String shortQuestion = "Cities from Erfurt to Weimar and from Munich to Jena, names only";
        String longQuestion = """
                List the cities from Erfurt to Weimar, both included, then from Munich to Jena, both included, in the
                order of the geography. Show only the names, no values.
                """;
        String typedQuestion = "erfurt..weimar and munich..jena cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Erfurt] : [Geo].[Geo].[Germany].[Thuringia].[Weimar],
                        [Geo].[Geo].[Germany].[Bavaria].[Munich] : [Geo].[Geo].[Germany].[Thuringia].[Jena]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar", "Munich", "Erfurt",
                "Jena");
    }

    /** Cousin of Erfurt, Thuringia's first city, under Bavaria is Munich, Bavaria's first. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCousinInBavaria(Art art) throws Exception {
        String shortQuestion = "The city of Bavaria at the position Erfurt has in Thuringia, names only";
        String longQuestion = """
                List the city that stands in Bavaria at the same position as Erfurt among the cities of Thuringia. Show
                only the names, no values.
                """;
        String typedQuestion = "bavarian city in erfurts position";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {Cousin([Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria])} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich");
    }
}
