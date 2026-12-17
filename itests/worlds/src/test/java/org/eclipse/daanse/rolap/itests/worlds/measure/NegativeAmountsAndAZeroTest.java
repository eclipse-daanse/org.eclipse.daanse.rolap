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
package org.eclipse.daanse.rolap.itests.worlds.measure;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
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
 * Sum, minimum and maximum take the values as they are: Weimar's two returns of -5 and -20 sum to -25 with a
 * largest of -5; Erfurt's 0 is a value, its smallest beside 40.
 */
class NegativeAmountsAndAZeroTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Erfurt 0 and 40, Weimar -5 and -20 (returns). */
    static final String SALES = """
            geo_id,amount
            2,0
            2,40
            3,-5
            3,-20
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Smallest", m -> m.aggregator(AggregatorDef.Standard.MIN).column(sales.columnNamed("amount")))
                .measure("Largest", m -> m.aggregator(AggregatorDef.Standard.MAX).column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /**
     * Weimar's returns of -5 and -20 sum to -25 with a largest of -5, and Erfurt's 0 is a value, its smallest
     * beside 40.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void weimarAndErfurt(Art art) throws Exception {
        String shortQuestion = "Amount, smallest and largest of Weimar and Erfurt";
        String longQuestion = """
                Show the Amount, the Smallest and the Largest of Weimar and of Erfurt.
                """;
        String typedQuestion = "weimar erfurt amount min max";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Smallest], [Measures].[Largest]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Weimar], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(-25.0);
        assertThat(SmallWorld.number(result, 2, 0)).isEqualTo(-5.0);
        assertThat(SmallWorld.number(result, 1, 1)).as("Erfurt's zero").isEqualTo(0.0);
    }
}
