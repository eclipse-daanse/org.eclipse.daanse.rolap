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
 * VisualTotals makes a parent the sum of the children shown after it, not of all its children: Thuringia shown with
 * Jena and Erfurt is 70, without Weimar's 5.
 */
class VisualTotalsSumTheShownCitiesTest {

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

    /** VisualTotals makes Thuringia the sum of the children shown after it: Jena 30 + Erfurt 40 = 70, without
     * Weimar's 5. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thuringiaIsTheSumOfJenaAndErfurt(Art art) throws Exception {
        String shortQuestion = "Thuringia as the total of Jena and Erfurt shown";
        String longQuestion = """
                Show the Amount of Thuringia, Jena and Erfurt, each place as the total of the places inside it that are
                shown after it.
                """;
        String typedQuestion = "thuringia = jena + erfurt shown";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       VisualTotals({[Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[Germany].[Thuringia].[Jena],
                                     [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Thuringia", "Jena", "Erfurt");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(70.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(30.0);
    }

    /** Without VisualTotals Thuringia is 75, Weimar's 5 included. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutVisualTotalsThuringiaHoldsWeimarToo(Art art) throws Exception {
        String shortQuestion = "Amount of Thuringia";
        String longQuestion = """
                Show the Amount of Thuringia.
                """;
        String typedQuestion = "thuringia amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(75.0);
    }
}
