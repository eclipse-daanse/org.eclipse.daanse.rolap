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

import java.util.List;
import java.util.Map;
import org.eclipse.daanse.olap.api.result.Result;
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
 * Order by two keys lets the second decide only where the first ties: the cities by their state's name upwards,
 * and within Thuringia by amount downwards -- Munich, Los Angeles, Paris, then Erfurt, Jena, Weimar. One key without a
 * break keeps the hierarchy, also over tuples.
 */
class OrderByTwoKeysTest {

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
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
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

    /** Order by the state name ascending, then Amount descending, gives Munich (Bavaria), Los Angeles
     * (California), Paris (Ile-de-France), then Thuringia's Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void stateThenAmount(Art art) throws Exception {
        String shortQuestion = "Cities by the name of their state, then by Amount, names only";
        String longQuestion = """
                List every city sorted regardless of country and state, first by the name of the place above it from A
                to Z, then by Amount from the largest to the smallest. Show only the names, no values.
                """;
        String typedQuestion = "cities by state name then amount";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Order([Geo].[Geo].[City].Members,
                             [Geo].[Geo].CurrentMember.Parent.Name, BASC,
                             [Measures].[Amount], BDESC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Los Angeles", "Paris", "Erfurt", "Jena",
                "Weimar");
    }

    /** The same two keys over tuples of a city and the amount order the tuples as the cities. */
    @NoQuestion("the same two keys over pairs of a city and the measure: checks the order of pairs")
    @ParameterizedTest
    @EnumSource(Art.class)
    void stateThenAmountOverTuples(Art art) throws Exception {
        Result result = ask(art, "SELECT {} ON 0, Order(CrossJoin([Geo].[Geo].[City].Members,"
                + " {[Measures].[Amount]}), [Geo].[Geo].CurrentMember.Parent.Name, BASC,"
                + " [Measures].[Amount], BDESC) ON 1 FROM [Sales]");
        assertThat(SmallWorld.tuples(result, 1).stream().map(tuple -> tuple.get(0)).toList())
                .containsExactly("Munich", "Los Angeles", "Paris", "Erfurt", "Jena", "Weimar");
    }

    /**
     * One key without a break keeps the hierarchy over tuples: by amount downwards the USA (160) before Germany (155),
     * there Bavaria (80) before Thuringia (75), France without sales last; by the order key downwards the names run
     * backwards at every level.
     */
    @NoQuestion("one key over pairs of a city and the measure, alone and before a key without ties")
    @ParameterizedTest
    @EnumSource(Art.class)
    void oneKeyKeepingTheHierarchyOverTuples(Art art) throws Exception {
        String byAmount = "[Measures].[Amount]";
        String byKey = "[Geo].[Geo].CurrentMember.OrderKey";
        List<Map.Entry<String, List<String>>> expected = List.of(
                Map.entry(byAmount,
                        List.of("Los Angeles", "Munich", "Erfurt", "Jena", "Weimar", "Paris")),
                Map.entry(byKey,
                        List.of("Los Angeles", "Weimar", "Jena", "Erfurt", "Munich", "Paris")));
        for (Map.Entry<String, List<String>> key : expected) {
            // alone, and before a second key that has no ties to break
            for (String keys : List.of(key.getKey() + ", DESC",
                    key.getKey() + ", DESC, [Geo].[Geo].CurrentMember.Name, BASC")) {
                Result result = ask(art, "SELECT {} ON 0, Order(CrossJoin([Geo].[Geo].[City].Members,"
                        + " {[Measures].[Amount]}), " + keys + ") ON 1 FROM [Sales]");
                assertThat(SmallWorld.tuples(result, 1).stream().map(tuple -> tuple.get(0)).toList()).as(keys)
                        .containsExactlyElementsOf(key.getValue());
            }
        }
    }
}
