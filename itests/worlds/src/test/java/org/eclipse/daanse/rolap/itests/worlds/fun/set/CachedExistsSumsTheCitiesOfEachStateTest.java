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
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * CachedExists keeps the members of a set that stand with a tuple, the answer kept under a key: per state the sum of
 * its own cities -- Bavaria 80, Thuringia 75. Over a crossing of states and genres it keeps the pairs of the current
 * state, the subtotal a client puts beside each state's rows (Thuringia 75 of Pop 40 and Rock 35); a tuple of a city's
 * state and a genre keeps the pairs of both; the second argument may be the member alone, as well as the tuple.
 *
 * <pre>
 * Jena Rock 30, Erfurt Pop 40, Weimar Rock 5, Munich Rock 80, Los Angeles Pop 160; Paris nothing
 * </pre>
 */
class CachedExistsSumsTheCitiesOfEachStateTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            """;

    static final String SALES = """
            geo_id,genre_id,amount
            1,1,30
            2,2,40
            3,1,5
            4,1,80
            6,2,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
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
                .description("Sales, one record per sale, by place and genre.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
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

    /** CachedExists keeps the cities that stand with each state, so the Sum is Bavaria 80 and Thuringia 75. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachStateItsCities(Art art) throws Exception {
        String shortQuestion = "Amount of the cities of each German state";
        String longQuestion = """
                For each state of Germany show a calculated value named Cities: the sum of the Amount of the cities that
                lie in that state.
                """;
        String typedQuestion = "sum of city amounts per german state";
        String mdx = """
                WITH
                    MEMBER [Measures].[Cities] AS
                        Sum(CachedExists([Geo].[Geo].[City].Members, ([Geo].[Geo].CurrentMember), "by state"),
                            [Measures].[Amount])
                SELECT {[Measures].[Cities]} ON COLUMNS,
                       [Geo].[Geo].[Germany].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Bavaria", "Thuringia");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(80.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(75.0);
    }

    private static final String PAIRS = "SET [Pairs] AS NonEmptyCrossJoin([Geo].[Geo].[State].Members,"
            + " [Genre].[Genre].[Genre].Members)";

    /** CachedExists over the crossing of states and genres keeps the pairs of the current state, so the Subtotal
     * is Bavaria 80, Thuringia 75 (Pop 40 + Rock 35) and California 160, with the member written alone or as a
     * tuple. */
    @NoQuestion("the subtotal a client writes beside a crossing, in two spellings of the same key")
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSubtotalOfAStateOverACrossingOfStatesAndGenres(Art art) throws Exception {
        for (String second : new String[] { "([Geo].[Geo].CurrentMember)", "[Geo].[Geo].CurrentMember" }) {
            Result result = ask(art, "WITH " + PAIRS + " MEMBER [Genre].[Genre].[Subtotal] AS"
                    + " Sum(CachedExists([Pairs], " + second + ", \"Pairs\"))"
                    + " SELECT {[Measures].[Amount]} ON 0, CrossJoin(Generate([Pairs], {[Geo].[Geo].CurrentMember}),"
                    + " {[Genre].[Genre].[Subtotal]}) ON 1 FROM [Sales]");
            assertThat(SmallWorld.tuples(result, 1)).as(second).containsExactly(List.of("Bavaria", "Subtotal"),
                    List.of("Thuringia", "Subtotal"), List.of("California", "Subtotal"));
            assertThat(SmallWorld.number(result, 0, 0)).as(second).isEqualTo(80.0);
            assertThat(SmallWorld.number(result, 0, 1)).as(second).isEqualTo(75.0);
            assertThat(SmallWorld.number(result, 0, 2)).as(second).isEqualTo(160.0);
        }
    }

    /** A tuple of a city's state and a genre keeps the pairs of both: Thuringia Pop 40 and Thuringia Rock 35. */
    @NoQuestion("checks which pairs a key of two places keeps")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTupleOfTwoMembersKeepsThePairsOfBoth(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Cities] AS Sum(CachedExists(NonEmptyCrossJoin("
                + "[Geo].[Geo].[City].Members, [Genre].[Genre].[Genre].Members),"
                + " ([Geo].[Geo].CurrentMember, [Genre].[Genre].CurrentMember), \"cities\"), [Measures].[Amount])"
                + " SELECT {[Measures].[Cities]} ON 0, CrossJoin({[Geo].[Geo].[Germany].[Thuringia]},"
                + " [Genre].[Genre].[Genre].Members) ON 1 FROM [Sales]");
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Thuringia", "Pop"),
                List.of("Thuringia", "Rock"));
        assertThat(SmallWorld.number(result, 0, 0)).as("Thuringia, Pop").isEqualTo(40.0);
        assertThat(SmallWorld.number(result, 0, 1)).as("Thuringia, Rock").isEqualTo(35.0);
    }
}
