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
package org.eclipse.daanse.rolap.itests.worlds.sort;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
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
 * TopCount and BottomCount over tuples of two hierarchies give exactly min(n, size) tuples in order: the best two are
 * Munich Rock 80 and Erfurt Jazz 40, the last two of those with sales Jena Rock 10 and Jena Pop 20, and ten of the four
 * tuples with sales are those four.
 */
class TopAndBottomCountOverTuplesTest {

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

    /** TopCount of two over the non-empty city and genre pairs gives the best in order: Munich Rock (80) and
     * Erfurt Jazz (40). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theTopTwo(Art art) throws Exception {
        String shortQuestion = "The two best city and genre pairs by Amount";
        String longQuestion = """
                Of every combination of Jena, Erfurt and Munich with the genres that is not empty by the Amount, show
                the Amount of the two with the highest Amount, the highest first.
                """;
        String typedQuestion = "best 2 city/genre combos by amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       TopCount(NonEmpty(CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                                    [Geo].[Geo].[Germany].[Thuringia].[Erfurt],
                                                 [Geo].[Geo].[Germany].[Bavaria].[Munich]},
                                                [Genre].[Genre].[Genre].Members),
                                      {[Measures].[Amount]}),
                                2, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Munich", "Rock"),
                List.of("Erfurt", "Jazz"));
    }

    /** BottomCount of two over the non-empty city and genre pairs gives the weakest in order: Jena Rock (10) and
     * Jena Pop (20). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theBottomTwo(Art art) throws Exception {
        String shortQuestion = "The two weakest city and genre pairs by Amount";
        String longQuestion = """
                Of every combination of Jena, Erfurt and Munich with the genres that is not empty by the Amount, show
                the Amount of the two with the lowest Amount, the lowest first.
                """;
        String typedQuestion = "worst 2 city + genre combos";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       BottomCount(NonEmpty(CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                                       [Geo].[Geo].[Germany].[Thuringia].[Erfurt],
                                                 [Geo].[Geo].[Germany].[Bavaria].[Munich]},
                                                [Genre].[Genre].[Genre].Members),
                                      {[Measures].[Amount]}),
                                2, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Jena", "Rock"),
                List.of("Jena", "Pop"));
    }

    /** TopCount asked for ten of the non-empty city and genre pairs returns only the four that have sales. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void moreThanThereAre(Art art) throws Exception {
        String shortQuestion = "The ten best city and genre pairs by Amount";
        String longQuestion = """
                Of every combination of Jena, Erfurt and Munich with the genres that is not empty by the Amount, show
                the Amount of the ten with the highest Amount, the highest first.
                """;
        String typedQuestion = "top 10 city genre combos";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       TopCount(NonEmpty(CrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                                    [Geo].[Geo].[Germany].[Thuringia].[Erfurt],
                                                 [Geo].[Geo].[Germany].[Bavaria].[Munich]},
                                                [Genre].[Genre].[Genre].Members),
                                      {[Measures].[Amount]}),
                                10, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).hasSize(4);
    }
}
