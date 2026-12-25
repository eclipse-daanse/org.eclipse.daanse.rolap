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
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.List;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Order without a break compares tuples position by position: Erfurt (40) before Jena (30) descending, within Jena Pop
 * (20) before Rock (10). Siblings of equal value stand in the order of their hierarchy, not as written, descending as
 * ascending and in a set of members as in a set of tuples: Erfurt's two empty pairs Pop before Rock, a constant key
 * Jazz, Pop, Rock. So answer both SSAS servers, so Mondrian sorts.
 */
class OrderOfTuplesWithoutABreakTest {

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

    /** Order descending without a break compares tuples position by position: Erfurt before Jena, and within each
     * city Pop before Rock (Erfurt's empty pairs stand in the order of the hierarchy). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void descending(Art art) throws Exception {
        String shortQuestion = "Amount of Jena and Erfurt by genre, largest first without breaking the geography";
        String longQuestion = """
                Show the Amount of every combination of Jena and Erfurt with Rock and Pop, sorted by Amount from the
                largest to the smallest without breaking the geography.
                """;
        String typedQuestion = "jena erfurt rock pop, high to low, keep cities together";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Order(CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                        [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},
                                       {[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]}),
                             [Measures].[Amount], DESC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(
                List.of("Erfurt", "Pop"), List.of("Erfurt", "Rock"),
                List.of("Jena", "Pop"), List.of("Jena", "Rock"));
    }

    /** Order ascending gives Jena first (30 < 40), within Jena Rock 10 before Pop 20, then Erfurt's empty pairs
     * Pop and Rock in the order of the hierarchy. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void ascending(Art art) throws Exception {
        String shortQuestion = "Amount of Jena and Erfurt by genre, smallest first without breaking the geography";
        String longQuestion = """
                Show the Amount of every combination of Jena and Erfurt with Rock and Pop, sorted by Amount from the
                smallest to the largest without breaking the geography.
                """;
        String typedQuestion = "jena erfurt rock pop, low to high, cities stay grouped";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Order(CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                        [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},
                                       {[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]}),
                             [Measures].[Amount], ASC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(
                List.of("Jena", "Rock"), List.of("Jena", "Pop"),
                List.of("Erfurt", "Pop"), List.of("Erfurt", "Rock"));
    }

    /** Siblings of equal value stand in the order of their hierarchy, not as written: a constant key gives Jazz,
     * Pop, Rock, and for Jena's pairs Pop before Rock. */
    @NoQuestion("a constant key: checks that ties stand in the order of their hierarchy")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTieStandsInTheOrderOfItsHierarchy(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, Order({[Genre].[Genre].[Rock],"
                + " [Genre].[Genre].[Pop], [Genre].[Genre].[Jazz]}, 1, DESC) ON 1 FROM [Sales]"), 1))
                .containsExactly("Jazz", "Pop", "Rock");
        assertThat(SmallWorld.tuples(ask(art, "SELECT {[Measures].[Amount]} ON 0,"
                + " Order(CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena]},"
                + " {[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]}), 1, DESC) ON 1 FROM [Sales]"), 1))
                .containsExactly(List.of("Jena", "Pop"), List.of("Jena", "Rock"));
    }
}
