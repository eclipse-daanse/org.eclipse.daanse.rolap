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
 * A cube Sales with a Geo dimension (Country, State, City) and the measure Amount: Jena 30, Erfurt 40, Weimar 5,
 * Munich 80, Los Angeles 160, and Paris without a sale. TopCount by a measure takes the n best in descending order:
 * the best three cities are Los Angeles, Munich, Erfurt. Where the set has fewer elements than asked for, it gives
 * all of them, best first: the five best of Thuringia are Erfurt, Jena, Weimar. A city without a sale has no value to
 * rank by and comes last, after Weimar's 5, though Paris stands first in the hierarchy. Without a value TopCount takes
 * the first n as they stand in the hierarchy, Paris and Munich.
 */
class TopCountTakesTheBestTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .description("Sales, one record per sale, by place from country down to city.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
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

    /** TopCount of three by Amount gives Los Angeles (160), Munich (80), Erfurt (40) in descending order. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theThreeBestCities(Art art) throws Exception {
        String shortQuestion = "The three best cities by Amount, names only";
        String longQuestion = """
                List the three cities with the highest Amount, the highest first. Show only the names, no values.
                """;
        String typedQuestion = "best 3 cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       TopCount([Geo].[Geo].[City].Members, 3, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich", "Erfurt");
    }

    /** TopCount of five over Thuringia's three cities gives all three, best first: Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void fewerCitiesThanAskedForAreAllOfThem(Art art) throws Exception {
        String shortQuestion = "The five best cities of Thuringia by Amount, names only";
        String longQuestion = """
                List the five cities of Thuringia with the highest Amount, the highest first. Show only the names, no
                values.
                """;
        String typedQuestion = "thuringia top five cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       TopCount([Geo].[Geo].[Germany].[Thuringia].Children, 5, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
    }

    /**
     * TopCount of all six cities ranks Paris, which sold nothing, last: Los Angeles (160), Munich (80), Erfurt (40), Jena
     * (30), Weimar (5), Paris (empty), though Paris stands first in the hierarchy.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityWithoutASaleIsRankedLast(Art art) throws Exception {
        String shortQuestion = "All six cities ranked by Amount, names only";
        String longQuestion = """
                List all six cities ranked by their Amount, the highest first, a city without a sale at the end. Show
                only the names, no values.
                """;
        String typedQuestion = "rank all 6 cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       TopCount([Geo].[Geo].[City].Members, 6, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).as("the empty city after the smallest figure").containsExactly(
                "Los Angeles", "Munich", "Erfurt", "Jena", "Weimar", "Paris");
    }

    /** TopCount of two without a value takes the first two cities as they stand: Paris, Munich. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutAValueTheFirstTwoAsTheyStand(Art art) throws Exception {
        String shortQuestion = "The first two cities, names only";
        String longQuestion = """
                List the first two cities, in the order of the geography, without ranking them by any value. Show only
                the names, no values.
                """;
        String typedQuestion = "first 2 cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       TopCount([Geo].[Geo].[City].Members, 2) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Paris", "Munich");
    }
}
