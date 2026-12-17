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
 * Hierarchize puts each parent before its children and siblings in the order of the hierarchy; Order without a break
 * sorts within each parent and keeps the parent first: Bavaria (80) before Thuringia (75), each with its cities.
 */
class HierarchizeAndOrderKeepParentsFirstTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Hierarchize of Jena, Thuringia, Germany and Munich puts each parent before its children, in the order of
     * the hierarchy: Germany, Munich, Thuringia, Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void hierarchizeAMixedSet(Art art) throws Exception {
        String shortQuestion = "Jena, Thuringia, Germany and Munich arranged by the geography, names only";
        String longQuestion = """
                List Jena, Thuringia, Germany and Munich arranged by the geography, each place before the places inside
                it. Show only the names, no values.
                """;
        String typedQuestion = "jena thuringia germany munich in geo order";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Hierarchize({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                    [Geo].[Geo].[Germany].[Thuringia],
                                    [Geo].[Geo].[Germany],
                                    [Geo].[Geo].[Germany].[Bavaria].[Munich]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Germany", "Munich", "Thuringia", "Jena");
    }

    /** Order descending without a break sorts within each parent and keeps the parent first: Bavaria (80),
     * Munich, Thuringia (75), Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void orderDescendingWithinParents(Art art) throws Exception {
        String shortQuestion = "States of Germany and their cities by Amount, each state before its cities, names only";
        String longQuestion = """
                List the states of Germany, the cities of Thuringia and the cities of Bavaria, sorted by Amount from the
                largest to the smallest without breaking the geography. Show only the names, no values.
                """;
        String typedQuestion = "states and cities by amount, state above its cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Order({[Geo].[Geo].[Germany].Children,
                              [Geo].[Geo].[Germany].[Thuringia].Children,
                              [Geo].[Geo].[Germany].[Bavaria].Children},
                             [Measures].[Amount], DESC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Bavaria", "Munich", "Thuringia", "Erfurt", "Jena",
                "Weimar");
    }
}
