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
 * Order describes one sequence and the rest keep it: by amount descending Los Angeles, Munich, Erfurt, Jena, Paris
 * and Weimar without sales last; Head and Tail cut its ends, NON EMPTY drops Weimar and keeps the rest in place, and
 * ordered again by the country of each city ascending the cities of one country keep their order by amount.
 */
class HeadTailAndNonEmptyKeepTheOrderTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Munich 80, Paris 20, Los Angeles 160; Weimar nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            4,80
            5,20
            6,160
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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Order by Amount descending gives Los Angeles, Munich, Erfurt, Jena, Paris (20) and Weimar, which has no
     * sales, last. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theWholeOrder(Art art) throws Exception {
        String shortQuestion = "Amount of every city, largest first";
        String longQuestion = """
                Show the Amount of every city, sorted by Amount from the largest to the smallest regardless of country
                and state.
                """;
        String typedQuestion = "cities by amount desc";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Order([Geo].[Geo].[City].Members, [Measures].[Amount], BDESC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1))
                .containsExactly("Los Angeles", "Munich", "Erfurt", "Jena", "Paris", "Weimar");
    }

    /** Head of three of that order is Los Angeles, Munich, Erfurt. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theHeadOfTheOrder(Art art) throws Exception {
        String shortQuestion = "The first three cities by Amount";
        String longQuestion = """
                Show the Amount of the first three of every city sorted by Amount from the largest to the smallest
                regardless of country and state.
                """;
        String typedQuestion = "top 3 cities amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Head(Order([Geo].[Geo].[City].Members, [Measures].[Amount], BDESC), 3) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich", "Erfurt");
    }

    /** Tail of three of that order is Jena, Paris, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theTailOfTheOrder(Art art) throws Exception {
        String shortQuestion = "The last three cities by Amount";
        String longQuestion = """
                Show the Amount of the last three of every city sorted by Amount from the largest to the smallest
                regardless of country and state.
                """;
        String typedQuestion = "bottom 3 cities by amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Tail(Order([Geo].[Geo].[City].Members, [Measures].[Amount], BDESC), 3) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jena", "Paris", "Weimar");
    }

    /** NON EMPTY drops Weimar and keeps the others in place: Los Angeles, Munich, Erfurt, Jena, Paris. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nonEmptyKeepsTheOrder(Art art) throws Exception {
        String shortQuestion = "Amount of every city that has an Amount, largest first";
        String longQuestion = """
                Show the Amount of every city that has an Amount, sorted by Amount from the largest to the smallest
                regardless of country and state.
                """;
        String typedQuestion = "sold cities only, biggest first";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       NON EMPTY Order([Geo].[Geo].[City].Members, [Measures].[Amount], BDESC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich", "Erfurt", "Jena", "Paris");
    }

    /** Ordering again by the country name ascending keeps each country's cities in order by amount: Paris
     * (France), Munich, Erfurt, Jena, Weimar (Germany), Los Angeles (USA). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aSecondKeyByTheCountry(Art art) throws Exception {
        String shortQuestion = "Cities by the name of their country, within a country by Amount";
        String longQuestion = """
                Show the Amount of every city sorted by Amount from the largest to the smallest regardless of country
                and state, and that list sorted by the name of the country of each city from A to Z regardless of
                country and state.
                """;
        String typedQuestion = "cities sorted by country name, then amount high to low";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Order(Order([Geo].[Geo].[City].Members, [Measures].[Amount], BDESC),
                             Ancestor([Geo].[Geo].CurrentMember, [Geo].[Geo].[Country]).Name, BASC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1))
                .containsExactly("Paris", "Munich", "Erfurt", "Jena", "Weimar", "Los Angeles");
    }
}
