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
 * Rank of a tuple counts only a full match: Jena's Rock is second of the pairs. Rank by value of a member outside the
 * set gives the place its value would take: Munich's 80 would stand first among Thuringia's cities.
 */
class TheRankOfATupleAndOfAnOutsiderTest {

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

    /** Rank of Jena's Rock in a list of two pairs is 2; Munich's 80, an outsider of Thuringia's cities, would
     * stand first (rank 1). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTupleAndAnOutsider(Art art) throws Exception {
        String shortQuestion = "Position of Jena with Rock in a list, and rank of Munich among Thuringia's cities";
        String longQuestion = """
                Make a list named Pairs of Erfurt together with Jazz, then Jena together with Rock. Show two calculated
                values: Pair, the position of Jena together with Rock in Pairs, and Outsider, the rank of Munich by
                Amount among the cities of Thuringia.
                """;
        String typedQuestion = "jena rock position in list; munich rank vs thuringia";
        String mdx = """
                WITH
                    SET [Pairs] AS
                        {([Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Genre].[Genre].[Jazz]),
                         ([Geo].[Geo].[Germany].[Thuringia].[Jena], [Genre].[Genre].[Rock])}
                    MEMBER [Measures].[Pair] AS
                        Rank(([Geo].[Geo].[Germany].[Thuringia].[Jena], [Genre].[Genre].[Rock]), [Pairs])
                    MEMBER [Measures].[Outsider] AS
                        Rank([Geo].[Geo].[Germany].[Bavaria].[Munich], [Geo].[Geo].[Germany].[Thuringia].Children,
                             [Measures].[Amount])
                SELECT {[Measures].[Pair], [Measures].[Outsider]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(2.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(1.0);
    }
}
