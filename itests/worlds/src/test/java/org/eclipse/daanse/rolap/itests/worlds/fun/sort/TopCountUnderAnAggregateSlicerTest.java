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
package org.eclipse.daanse.rolap.itests.worlds.fun.sort;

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
 * TopCount ranks by the measure in the context of an aggregated slicer: under Rock and Pop together Munich (80) and
 * Jena (30) lead, under every genre Munich (80) and Erfurt (40) -- the same through a named set of the genres.
 */
class TopCountUnderAnAggregateSlicerTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Under Rock and Pop aggregated in the slicer, TopCount of two by Amount gives Munich (80) and Jena (30). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void rockAndPop(Art art) throws Exception {
        String shortQuestion = "The two best cities by Amount for Rock and Pop together";
        String longQuestion = """
                Define a genre named RockPop that combines Rock and Pop. For RockPop, show the Amount of the two cities
                with the highest Amount, the highest first.
                """;
        String typedQuestion = "top 2 cities for rock and pop combined";
        String mdx = """
                WITH
                    MEMBER [Genre].[Genre].[RockPop] AS
                        Aggregate({[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]})
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       TopCount([Geo].[Geo].[City].Members, 2, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                WHERE [Genre].[Genre].[RockPop]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Jena");
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(30.0);
    }

    /** The same aggregate built from a named set of Rock and Pop gives Munich and Jena as well. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void throughANamedSet(Art art) throws Exception {
        String shortQuestion = "The two best cities by Amount for a list of Rock and Pop together";
        String longQuestion = """
                Make a list named RP of Rock and Pop, and define a genre named RockPop that combines the genres of RP.
                For RockPop, show the Amount of the two cities with the highest Amount, the highest first.
                """;
        String typedQuestion = "best two cities, rock+pop list";
        String mdx = """
                WITH
                    SET [RP] AS {[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]}
                    MEMBER [Genre].[Genre].[RockPop] AS Aggregate([RP])
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       TopCount([Geo].[Geo].[City].Members, 2, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                WHERE [Genre].[Genre].[RockPop]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Jena");
    }

    /** Under every genre TopCount of two by Amount gives Munich (80) and Erfurt (40). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyGenre(Art art) throws Exception {
        String shortQuestion = "The two best cities by Amount";
        String longQuestion = """
                Show the Amount of the two cities with the highest Amount, the highest first.
                """;
        String typedQuestion = "2 best cities";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       TopCount([Geo].[Geo].[City].Members, 2, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt");
    }
}
