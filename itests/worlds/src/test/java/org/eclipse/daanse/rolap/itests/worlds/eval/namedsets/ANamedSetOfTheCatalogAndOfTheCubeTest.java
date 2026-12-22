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
package org.eclipse.daanse.rolap.itests.worlds.eval.namedsets;

import static org.assertj.core.api.Assertions.assertThat;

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
 * A named set of the cube wins over one of the same name of the catalog; a set of the catalog combines with other sets
 * and fails in a cube without what it names; an unknown set fails the query.
 */
class ANamedSetOfTheCatalogAndOfTheCubeTest {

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
                        .column(sales.columnNamed("amount")))
                .namedSet("Places", "{[Geo].[Geo].[Germany].[Thuringia].[Jena]}"))
                .cube("Totals", c -> c.description("The same sales as one total, with no breakdown by place.")
                        .facts(RelationalSource.Table.of(sales))
                        .measure("Amount", m -> m.description("Amount sold, summed over all sales as one total.")
                                .column(sales.columnNamed("amount"))))
                .namedSet("Places", "{[Geo].[Geo].[Germany].[Bavaria].[Munich]}")
                .namedSet("East", "{[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                        + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}")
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

    /** A named set of the cube wins over one of the same name of the catalog: Places gives Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCubesSetWins(Art art) throws Exception {
        String shortQuestion = "Amount of the places of the list Places";
        String longQuestion = """
                Show the Amount of the places of the list Places.
                """;
        String typedQuestion = "amount for list Places";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Places] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jena");
    }

    /** A set of the catalog combines with other sets: its intersection with Erfurt and Munich gives Erfurt. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCatalogSetCombines(Art art) throws Exception {
        String shortQuestion = "Amount of the places of the list East that are also Erfurt or Munich";
        String longQuestion = """
                Show the Amount of the places of the list East that are also among Erfurt and Munich.
                """;
        String typedQuestion = "East list but only erfurt/munich, amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Intersect([East], {[Geo].[Geo].[Germany].[Thuringia].[Erfurt],
                                          [Geo].[Geo].[Germany].[Bavaria].[Munich]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt");
    }

    /** A set that exists nowhere fails the query with a message naming "Nowhere". */
    @NoQuestion("fails on purpose: a list that does not exist")
    @ParameterizedTest
    @EnumSource(Art.class)
    void anUnknownSetFails(Art art) throws Exception {
        String failure;
        try {
            ask(art, "SELECT {[Measures].[Amount]} ON 0, [Nowhere] ON 1 FROM [Sales]");
            failure = "answered";
        } catch (RuntimeException e) {
            failure = String.valueOf(e.getMessage()) + (e.getCause() == null ? "" : e.getCause().getMessage());
        }
        assertThat(failure).contains("Nowhere");
    }

    /**
     * A set of the catalog in a cube without what it names: a query naming East in a cube without the cities fails on
     * the city its formula names, as Mondrian resolves a set of the schema in the cube of the query -- the cube still
     * answers its total.
     */
    @NoQuestion("fails on purpose: a list of the catalog in a cube without what it names")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCatalogSetIsNotInACubeWithoutWhatItNames(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "SELECT {[Measures].[Amount]} ON 0 FROM [Totals]"), 0)).isEqualTo(315.0);
        String failure;
        try {
            ask(art, "SELECT {[Measures].[Amount]} ON 0, [East] ON 1 FROM [Totals]");
            failure = "answered";
        } catch (RuntimeException e) {
            failure = String.valueOf(e.getMessage()) + (e.getCause() == null ? "" : e.getCause().getMessage());
        }
        assertThat(failure).contains("[Geo].[Geo].[Germany].[Thuringia].[Jena]").contains("'Totals'");
    }
}
