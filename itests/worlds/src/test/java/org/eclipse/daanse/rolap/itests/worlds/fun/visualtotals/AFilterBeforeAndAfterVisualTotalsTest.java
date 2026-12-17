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
package org.eclipse.daanse.rolap.itests.worlds.fun.visualtotals;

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
 * A filter after VisualTotals judges the visual total and leaves it as it is -- Thuringia over Jena and Erfurt is
 * 70 and stays 70, though both cities fall below 50; a filter before it leaves out what it drops -- Thuringia over
 * Erfurt alone is 40.
 */
class AFilterBeforeAndAfterVisualTotalsTest {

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

    /** A Filter after VisualTotals judges the visual total and leaves it as it is: Thuringia over Jena and Erfurt
     * stays 70 (above 50), though both cities are below 50. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void filterAfter(Art art) throws Exception {
        String shortQuestion = "Thuringia as the total of Jena and Erfurt shown, if above 50";
        String longQuestion = """
                Show the Amount of Thuringia, Jena and Erfurt, each place as the total of the places inside it that are
                shown after it, keeping only those whose Amount is greater than 50.
                """;
        String typedQuestion = "thuringia visual total of jena erfurt, only if >50";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Filter(VisualTotals({[Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[Germany].[Thuringia].[Jena],
                                            [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}),
                              [Measures].[Amount] > 50) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Thuringia");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(70.0);
    }

    /** A Filter before VisualTotals leaves out what it drops: with Jena (30) gone, Thuringia over Erfurt alone is
     * 40. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void filterBefore(Art art) throws Exception {
        String shortQuestion = "Of Thuringia, Jena and Erfurt those above 35, Thuringia as the total of those shown";
        String longQuestion = """
                Of Thuringia, Jena and Erfurt keep those whose Amount is greater than 35, and show their Amount, each
                place as the total of the places inside it that are shown after it.
                """;
        String typedQuestion = "thuringia jena erfurt over 35, thuringia re-totalled";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       VisualTotals(Filter({[Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[Germany].[Thuringia].[Jena],
                                            [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},
                                           [Measures].[Amount] > 35)) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Thuringia", "Erfurt");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(40.0);
    }
}
