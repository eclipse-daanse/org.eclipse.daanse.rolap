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

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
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
 * A distinct count over overlapping parts counts each customer once, never the sum of the parts: Jena (Anna, Ben) and
 * Erfurt (Ben, Clara) are three at Thuringia, in a set slicer and in an Aggregate shown beside them in one pass; over
 * tuples of two hierarchies too -- Rock in Jena and in Weimar is Anna alone, Rock and Pop over Thuringia's cities are
 * Anna and Ben.
 */
class ADistinctCountOverTuplesOfTwoHierarchiesTest {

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

    /** Who bought what where: Jena Rock Anna, Pop Ben; Erfurt Rock Ben, Jazz Clara; Weimar Rock Anna; Munich Pop David. */
    static final String SALES = """
            geo_id,genre_id,customer,amount
            1,1,Anna,10
            1,2,Ben,20
            2,1,Ben,40
            2,3,Clara,5
            3,1,Anna,80
            4,2,David,1
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("customer", ValueKind.STRING).column("amount", ValueKind.INTEGER)))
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Customers", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("customer"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Beside each other Jena and Erfurt have 2 and 2 customers, the aggregate of both and Thuringia 3 and
     * 3. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void oneLevelUpAndInOnePass(Art art) throws Exception {
        String shortQuestion = "Customers of Jena, Erfurt, both combined and Thuringia";
        String longQuestion = """
                Define a place named Both that combines Jena and Erfurt. Show the Customers of Jena, of Erfurt, of Both
                and of Thuringia.
                """;
        String typedQuestion = "how many customers jena, erfurt, both, thuringia";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Both] AS
                        Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                   [Geo].[Geo].[Germany].[Thuringia].[Erfurt]})
                SELECT {[Measures].[Customers]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt],
                        [Geo].[Geo].[Both], [Geo].[Geo].[Germany].[Thuringia]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1),
                SmallWorld.number(result, 0, 2), SmallWorld.number(result, 0, 3))).as("Jena, Erfurt, both, Thuringia")
                .containsExactly(2.0, 2.0, 3.0, 3.0);
    }

    /** A slicer of Jena and Erfurt counts three customers, not 2 + 2. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aSetSlicer(Art art) throws Exception {
        String shortQuestion = "Customers of Jena and Erfurt together";
        String longQuestion = """
                For Jena and Erfurt together, show the Customers.
                """;
        String typedQuestion = "unique customers jena and erfurt";
        String mdx = """
                SELECT {[Measures].[Customers]} ON COLUMNS
                FROM [Sales]
                WHERE {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(3.0);
    }

    /** Over tuples of two hierarchies, Rock in Jena and in Weimar counts one customer, and Rock and Pop
     * over the cities of Thuringia two. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void tuplesOfTwoHierarchies(Art art) throws Exception {
        String shortQuestion = "Customers of Rock in Jena and Weimar, and of Rock and Pop in Thuringia";
        String longQuestion = """
                Define a place named RockHere that combines Jena together with Rock and Weimar together with Rock, and a
                place named RockAndPop that combines every combination of the cities of Thuringia with Rock and Pop.
                Show the Customers of RockHere and of RockAndPop.
                """;
        String typedQuestion = "customers: rock in jena/weimar; rock+pop thuringia";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[RockHere] AS
                        Aggregate({([Geo].[Geo].[Germany].[Thuringia].[Jena], [Genre].[Genre].[Rock]),
                                   ([Geo].[Geo].[Germany].[Thuringia].[Weimar], [Genre].[Genre].[Rock])})
                    MEMBER [Geo].[Geo].[RockAndPop] AS
                        Aggregate(CrossJoin([Geo].[Geo].[Germany].[Thuringia].Children,
                                            {[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]}))
                SELECT {[Measures].[Customers]} ON COLUMNS,
                       {[Geo].[Geo].[RockHere], [Geo].[Geo].[RockAndPop]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1)))
                .as("Rock in Jena and Weimar, Rock and Pop in Thuringia").containsExactly(1.0, 2.0);
    }
}
