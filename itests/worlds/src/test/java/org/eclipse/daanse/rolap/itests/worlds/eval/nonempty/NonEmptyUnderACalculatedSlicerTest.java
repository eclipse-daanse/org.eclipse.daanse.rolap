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
package org.eclipse.daanse.rolap.itests.worlds.eval.nonempty;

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
 * NON EMPTY under a calculated slicer keeps what the slicer means: over Jena the genres Pop and Rock, over Jena, Erfurt
 * and Weimar all three, over no city none, and under a set slicer of Jena and Erfurt all three.
 */
class NonEmptyUnderACalculatedSlicerTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            3,Jazz
            """;

    /** Jena Rock 10 and Pop 20, Erfurt Jazz 40, Munich Rock 80; Weimar nothing. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            1,2,20
            2,3,40
            4,1,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask question) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(question);
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void byTheSlicer(Art art) throws Exception {
        String rows = "SELECT {[Measures].[Amount]} ON 0, NON EMPTY [Genre].[Genre].[Genre].Members ON 1 FROM"
                + " [Sales] WHERE ";
        String shortQuestion = "Genres with an Amount in Jena";
        String longQuestion = """
                Taking Jena as one place, show the Amount of every genre that has one, the genres in the rows.
                """;
        String typedQuestion = "genres w/ amount jena";
        String mdx = "WITH MEMBER [Geo].[Geo].[X] AS"
                + " Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena]}) " + rows
                + "[Geo].[Geo].[X]";
        assertThat(SmallWorld.names(ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx)), 1)).containsExactly("Pop", "Rock");
        String shortQuestion2 = "Genres with an Amount in Jena, Erfurt and Weimar together";
        String longQuestion2 = """
                Taking Jena, Erfurt and Weimar together as one place, show the Amount of every genre that has one, the genres in the rows.
                """;
        String typedQuestion2 = "genres amount jena+erfurt+weimar";
        String mdx2 = "WITH MEMBER [Geo].[Geo].[X] AS"
                + " Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Weimar]})"
                + " " + rows + "[Geo].[Geo].[X]";
        assertThat(SmallWorld.names(ask(art, Ask.of(shortQuestion2, longQuestion2, typedQuestion2, mdx2)), 1)).containsExactly("Jazz", "Pop", "Rock");
        String shortQuestion3 = "Genres with an Amount in a place of no city";
        String longQuestion3 = """
                Taking a place made of no city at all, show the Amount of every genre that has one, the genres in the rows.
                """;
        String typedQuestion3 = "genres amount empty place";
        String mdx3 = "WITH MEMBER [Geo].[Geo].[X] AS Aggregate({})"
                + " " + rows + "[Geo].[Geo].[X]";
        assertThat(SmallWorld.names(ask(art, Ask.of(shortQuestion3, longQuestion3, typedQuestion3, mdx3)),
                1)).isEmpty();
        String shortQuestion4 = "Genres with an Amount in Jena and Erfurt";
        String longQuestion4 = """
                For Jena and Erfurt, show the Amount of every genre that has one, the genres in the rows.
                """;
        String typedQuestion4 = "genres amount jena erfurt";
        String mdx4 = rows + "{[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}";
        assertThat(SmallWorld.names(ask(art, Ask.of(shortQuestion4, longQuestion4, typedQuestion4, mdx4)), 1))
                .containsExactly("Jazz", "Pop", "Rock");
    }
}
