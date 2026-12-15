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
package org.eclipse.daanse.rolap.itests.worlds.fun.set;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
 * CrossJoin and the operator * pair every element of the first set with every element of the second, in their
 * order; NonEmptyCrossJoin keeps the pairs with facts. Jena sold Rock and Pop, Erfurt Jazz, Weimar nothing.
 */
class ACrossJoinOfCitiesAndGenresTest {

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
        return Olap.catalog("Shop").schema(world.schema())
                .description("A record shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "genre", Target.in("Sales", ElementType.DIMENSION, "[Genre]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place and genre.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of the record sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** CrossJoin of Thuringia's three cities with the three genres gives nine pairs, starting Erfurt Jazz, Erfurt
     * Pop, Erfurt Rock, Jena Jazz. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyCityWithEveryGenre(Art art) throws Exception {
        String shortQuestion = "Every city of Thuringia with every genre, names only";
        String longQuestion = """
                List every combination of the cities of Thuringia with the genres, in the order of the geography and of
                the genres. Show only the names, no values.
                """;
        String typedQuestion = "thuringia cities x all genres";
        String mdx = """
                SELECT {} ON COLUMNS,
                       CrossJoin([Geo].[Geo].[Germany].[Thuringia].Children,
                                 [Genre].[Genre].[Genre].Members) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).hasSize(9).startsWith(List.of("Erfurt", "Jazz"),
                List.of("Erfurt", "Pop"), List.of("Erfurt", "Rock"), List.of("Jena", "Jazz"));
    }

    /** NonEmptyCrossJoin keeps only the pairs with facts: Erfurt Jazz, Jena Pop, Jena Rock (10). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void onlyThePairsWithSales(Art art) throws Exception {
        String shortQuestion = "Amount of the cities of Thuringia by genre, where sold";
        String longQuestion = """
                Show the Amount of every combination of the cities of Thuringia with the genres that has sales.
                """;
        String typedQuestion = "thuringia city/genre amounts, nonempty only";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       NonEmptyCrossJoin([Geo].[Geo].[Germany].[Thuringia].Children,
                                         [Genre].[Genre].[Genre].Members) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Erfurt", "Jazz"), List.of("Jena", "Pop"),
                List.of("Jena", "Rock"));
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(10.0);
    }

    /** The operator * pairs Jena with Rock, then Jena with Pop, in the written order. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theStarOperatorKeepsTheWrittenOrder(Art art) throws Exception {
        String shortQuestion = "Jena with Rock, then Jena with Pop, names only";
        String longQuestion = """
                List Jena together with Rock, then Jena together with Pop. Show only the names, no values.
                """;
        String typedQuestion = "jena rock, jena pop";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Jena]} * {[Genre].[Genre].[Rock],
                                                                     [Genre].[Genre].[Pop]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Jena", "Rock"), List.of("Jena", "Pop"));
    }
}
