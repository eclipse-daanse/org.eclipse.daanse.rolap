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
 * Hierarchize orders pairs position by position, the first difference decides: PRE puts a parent before its
 * children in every position, POST its children before it -- the all genres after Rock as well.
 */
class HierarchizeOverPairsTest {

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
                .description("Sales, one record per sale, by place and genre.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of what was sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Hierarchize orders pairs position by position with a parent before its children: Germany/All Genres,
     * Germany/Rock, Thuringia/All Genres, Thuringia/Rock. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void pre(Art art) throws Exception {
        String shortQuestion = "Four pairs of place and genre, each place before the places inside it, names only";
        String longQuestion = """
                List Germany together with Rock, Thuringia together with the total of the genres, Germany together with
                the total of the genres and Thuringia together with Rock, arranged by the geography and the genres, each
                place before the places inside it. Show only the names, no values.
                """;
        String typedQuestion = "4 place/genre pairs, parents before children";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Hierarchize({([Geo].[Geo].[Germany], [Genre].[Genre].[Rock]),
                                    ([Geo].[Geo].[Germany].[Thuringia], [Genre].[Genre].[All Genres]),
                                    ([Geo].[Geo].[Germany], [Genre].[Genre].[All Genres]),
                                    ([Geo].[Geo].[Germany].[Thuringia], [Genre].[Genre].[Rock])}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1))
                .containsExactly(List.of("Germany", "All Genres"), List.of("Germany", "Rock"),
                        List.of("Thuringia", "All Genres"), List.of("Thuringia", "Rock"));
    }

    /** Hierarchize with POST orders pairs position by position with children before parents: Thuringia/Rock,
     * Thuringia/All Genres, Germany/Rock, Germany/All Genres. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void post(Art art) throws Exception {
        String shortQuestion = "Four pairs of place and genre, each place after the places inside it, names only";
        String longQuestion = """
                List Germany together with Rock, Thuringia together with the total of the genres, Germany together with
                the total of the genres and Thuringia together with Rock, arranged by the geography and the genres, each
                place after the places inside it. Show only the names, no values.
                """;
        String typedQuestion = "4 place/genre pairs, children before parents";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Hierarchize({([Geo].[Geo].[Germany], [Genre].[Genre].[Rock]),
                                    ([Geo].[Geo].[Germany].[Thuringia], [Genre].[Genre].[All Genres]),
                                    ([Geo].[Geo].[Germany], [Genre].[Genre].[All Genres]),
                                    ([Geo].[Geo].[Germany].[Thuringia], [Genre].[Genre].[Rock])},
                                   POST) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1))
                .containsExactly(List.of("Thuringia", "Rock"), List.of("Thuringia", "All Genres"),
                        List.of("Germany", "Rock"), List.of("Germany", "All Genres"));
    }
}
