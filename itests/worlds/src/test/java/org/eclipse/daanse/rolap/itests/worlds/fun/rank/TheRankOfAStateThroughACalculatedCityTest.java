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
package org.eclipse.daanse.rolap.itests.worlds.fun.rank;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;

import java.util.List;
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
 * A state is ranked among its siblings, a calculated city under it carries that place (Bavaria 1, Thuringia 2, Saxony
 * 3), and a filter on the place of the parent keeps every city of the two leading states (175 together); a further
 * condition on the parent's value leaves only Bavaria, still with both its cities (100).
 */
class TheRankOfAStateThroughACalculatedCityTest {

    /** Bavaria 100 (Munich 80, Nuremberg 20), Thuringia 75 (Erfurt 40, Jena 30, Weimar 5), Saxony 40. */
    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,Germany,Bavaria,Nuremberg
            6,Germany,Saxony,Leipzig
            7,Germany,Saxony,Dresden
            """;

    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            5,20
            6,25
            7,15
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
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

    /** A calculated city under each state carries the state's place among its siblings by Amount: Bavaria 1,
     * Thuringia 2, Saxony 3. */
    @NoQuestion("calculated cities under each state that carry the state's place: checks their context")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCalculatedCityCarriesThePlace(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Geo].[Geo].[Germany].[Bavaria].[BavariaPlace] AS"
                + " Rank([Geo].[Geo].[Germany].[Bavaria], Order([Geo].[Geo].[Germany].Children,"
                + " [Measures].[Amount], BDESC)) MEMBER [Geo].[Geo].[Germany].[Thuringia].[ThuringiaPlace] AS"
                + " Rank([Geo].[Geo].[Germany].[Thuringia], Order([Geo].[Geo].[Germany].Children,"
                + " [Measures].[Amount], BDESC)) MEMBER [Geo].[Geo].[Germany].[Saxony].[SaxonyPlace] AS"
                + " Rank([Geo].[Geo].[Germany].[Saxony], Order([Geo].[Geo].[Germany].Children,"
                + " [Measures].[Amount], BDESC))"
                + " SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Germany].[Bavaria].[BavariaPlace],"
                + " [Geo].[Geo].[Germany].[Thuringia].[ThuringiaPlace], [Geo].[Geo].[Germany].[Saxony].[SaxonyPlace]}"
                + " ON 1 FROM [Sales]");
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1),
                SmallWorld.number(result, 0, 2))).containsExactly(1.0, 2.0, 3.0);
    }

    /** Filtering the cities by the place of their parent state (at most 2) keeps the cities of Bavaria and
     * Thuringia: Munich, Nuremberg, Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCitiesOfTheLeadingStates(Art art) throws Exception {
        String shortQuestion = "The cities of the two leading German states";
        String longQuestion = """
                Define a calculated value named ParentPlace: the position of the place above the city in the states of
                Germany sorted by Amount from the largest to the smallest regardless of country and state. Make a list
                named Best of the cities whose ParentPlace is at most 2, and a calculated value named Chosen: the sum of
                the Amount over Best. Show the Amount of the cities of Best.
                """;
        String typedQuestion = "cities of top 2 german states";
        String mdx = """
                WITH
                    MEMBER [Measures].[ParentPlace] AS
                        Rank([Geo].[Geo].CurrentMember.Parent,
                             Order([Geo].[Geo].[Germany].Children, [Measures].[Amount], BDESC))
                    SET [Best] AS
                        Filter([Geo].[Geo].[City].Members, [Measures].[ParentPlace] <= 2)
                    MEMBER [Measures].[Chosen] AS
                        Sum([Best], [Measures].[Amount])
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Best] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Nuremberg", "Erfurt", "Jena", "Weimar");
    }

    /** The Sum over the cities of the two leading states is 175: Bavaria 100 + Thuringia 75. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theAmountOfTheLeadingStates(Art art) throws Exception {
        String shortQuestion = "Amount of the cities of the two leading German states";
        String longQuestion = """
                Define a calculated value named ParentPlace: the position of the place above the city in the states of
                Germany sorted by Amount from the largest to the smallest regardless of country and state. Make a list
                named Best of the cities whose ParentPlace is at most 2, and show a calculated value named Chosen: the
                sum of the Amount over Best.
                """;
        String typedQuestion = "amount of cities in the 2 best states";
        String mdx = """
                WITH
                    MEMBER [Measures].[ParentPlace] AS
                        Rank([Geo].[Geo].CurrentMember.Parent,
                             Order([Geo].[Geo].[Germany].Children, [Measures].[Amount], BDESC))
                    SET [Best] AS
                        Filter([Geo].[Geo].[City].Members, [Measures].[ParentPlace] <= 2)
                    MEMBER [Measures].[Chosen] AS
                        Sum([Best], [Measures].[Amount])
                SELECT {[Measures].[Chosen]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(175.0);
    }

    /** Adding the condition that the state sold more than 80 leaves Bavaria with both its cities, Munich and
     * Nuremberg, 100 together. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aValueConditionLeavesFewerStates(Art art) throws Exception {
        String shortQuestion = "Cities of the two leading states whose state sold more than 80";
        String longQuestion = """
                Define a calculated value named ParentPlace: the position of the place above the city in the states of
                Germany sorted by Amount from the largest to the smallest regardless of country and state. Make a list
                named Best of the cities whose ParentPlace is at most 2 and the Amount of the place above it is greater
                than 80. Show a calculated value named Chosen: the sum of the Amount over Best, for the cities of Best.
                """;
        String typedQuestion = "cities in top-2 states, state over 80";
        String mdx = """
                WITH
                    MEMBER [Measures].[ParentPlace] AS
                        Rank([Geo].[Geo].CurrentMember.Parent,
                             Order([Geo].[Geo].[Germany].Children, [Measures].[Amount], BDESC))
                    SET [Best] AS
                        Filter([Geo].[Geo].[City].Members, [Measures].[ParentPlace] <= 2
                               AND ([Measures].[Amount], [Geo].[Geo].CurrentMember.Parent) > 80)
                    MEMBER [Measures].[Chosen] AS
                        Sum([Best], [Measures].[Amount])
                SELECT {[Measures].[Chosen]} ON COLUMNS,
                       [Best] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Nuremberg");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(100.0);
    }
}
