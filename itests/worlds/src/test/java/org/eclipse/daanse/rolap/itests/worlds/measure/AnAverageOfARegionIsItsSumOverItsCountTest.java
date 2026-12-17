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
 * An average over a region of several leaves is the sum over the count of all its facts, never the mean of the
 * leaves' means: Thuringia's sales 30, 10, 40 and 5 average 21.25 (the cities' means 20, 40, 5 would give 21.67);
 * Jena and Munich in the slicer average 40, not 50.
 */
class AnAverageOfARegionIsItsSumOverItsCountTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30 and 10, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            1,10
            2,40
            3,5
            4,80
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
                .measure("Average", m -> m.aggregator(AggregatorDef.Standard.AVG).column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /**
     * Thuringia's sales 30, 10, 40 and 5 average 21.25, the sum over the count of all facts, not 21.67, the mean of
     * the cities' means 20, 40 and 5.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thuringia(Art art) throws Exception {
        String shortQuestion = "Average of Thuringia";
        String longQuestion = """
                For Thuringia, show the Average.
                """;
        String typedQuestion = "thuringia average";
        String mdx = """
                SELECT {[Measures].[Average]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(21.25);
    }

    /**
     * Jena and Munich in a slicer average 40, the sum 120 over their 3 sales (30, 10, 80), not the mean of the two
     * means, 50.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jenaAndMunichTogether(Art art) throws Exception {
        String shortQuestion = "Average of Jena and Munich together";
        String longQuestion = """
                For Jena and Munich together, show the Average.
                """;
        String typedQuestion = "avg for jena and munich combined";
        String mdx = """
                SELECT {[Measures].[Average]} ON COLUMNS
                FROM [Sales]
                WHERE {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Bavaria].[Munich]}
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(40.0);
    }
}
