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
package org.eclipse.daanse.rolap.itests.worlds.eval.slicer;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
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
 * A distinct count under a slicer of calculated aggregates counts each customer once over the cross of their ranges:
 * Jena and Erfurt with Rock and Pop are Anna and Ben, two -- as a tuple and as a CrossJoin alike; one aggregate beside
 * a plain member too (Jena and Erfurt with Rock: Anna and Ben).
 */
class ADistinctCountUnderASlicerOfAggregatesTest {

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

    /**
     * Who bought what where: Jena Rock Anna, Pop Ben; Erfurt Rock Ben, Jazz Clara; Weimar Rock Anna; Munich Pop David.
     */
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


    /** Under a slicer of aggregates each customer counts once over the cross of their ranges: Jena and
     * Erfurt with Rock and Pop give two, as a tuple and as a CrossJoin alike; Jena and Erfurt with Rock
     * give two, and Jena with Rock one. */
    @NoQuestion("checks a set in the slicer")
    @ParameterizedTest
    @EnumSource(Art.class)
    void tupleAndCrossJoin(Art art) throws Exception {
        String with = "WITH MEMBER [Geo].[Geo].[East] AS Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]})"
                + " MEMBER [Genre].[Genre].[RockPop] AS Aggregate({[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]}) ";
        String select = "SELECT {[Measures].[Customers]} ON 0 FROM [Sales] WHERE ";
        assertThat(SmallWorld.number(ask(art, with + select + "([Geo].[Geo].[East],"
                + " [Genre].[Genre].[RockPop])"), 0)).isEqualTo(2.0);
        assertThat(SmallWorld.number(ask(art, with + select + "CrossJoin({[Geo].[Geo].[East]},"
                + " {[Genre].[Genre].[RockPop]})"), 0))
                .isEqualTo(2.0);
        assertThat(SmallWorld.number(ask(art, with + select + "([Geo].[Geo].[East],"
                + " [Genre].[Genre].[Rock])"), 0)).isEqualTo(2.0);
        assertThat(SmallWorld.number(ask(art, with + select + "([Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Genre].[Genre].[Rock])"), 0)).isEqualTo(1.0);
    }

    /**
     * An aggregate of tuples of the city and the genre, in a slicer set beside Munich, covers the facts of its tuples:
     * Jena's Pop is Ben, Erfurt's Jazz Clara, Munich David -- three; not Jena's Anna, who bought Rock.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anAggregateOfTuplesBesideACity(Art art) throws Exception {
        String shortQuestion = "Customers of Jena's Pop and Erfurt's Jazz together with Munich";
        String longQuestion = """
                Define a place named Mixed in the geography that combines Jena together with Pop and Erfurt together
                with Jazz. For the place Mixed and for Munich together, show the Customers.
                """;
        String typedQuestion = "customers: jena pop + erfurt jazz + munich";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Mixed] AS
                        Aggregate({([Geo].[Geo].[Germany].[Thuringia].[Jena], [Genre].[Genre].[Pop]),
                                   ([Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Genre].[Genre].[Jazz])})
                SELECT {[Measures].[Customers]} ON COLUMNS
                FROM [Sales]
                WHERE {[Geo].[Geo].[Mixed], [Geo].[Geo].[Germany].[Bavaria].[Munich]}
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(3.0);
    }
}
