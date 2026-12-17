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

import java.util.ArrayList;
import java.util.List;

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
 * Measures over the same column with sum, count, minimum, maximum, average and distinct count: Thuringia's four sales
 * (Jena 30 and 10, Erfurt 40, Weimar 5) sum to 85, the smallest is 5, the largest 40, the average 21.25, and they come
 * from three cities.
 */
class TheAggregatorsOfOneColumnTest {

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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Sales", m -> m.aggregator(AggregatorDef.Standard.COUNT).column(sales.columnNamed("amount")))
                .measure("Smallest", m -> m.aggregator(AggregatorDef.Standard.MIN).column(sales.columnNamed("amount")))
                .measure("Largest", m -> m.aggregator(AggregatorDef.Standard.MAX).column(sales.columnNamed("amount")))
                .measure("Average", m -> m.aggregator(AggregatorDef.Standard.AVG).column(sales.columnNamed("amount")))
                .measure("Cities", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("geo_id"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** The six measures of the first row. */
    private static List<Double> measuresOf(Result result) {
        List<Double> values = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            values.add(SmallWorld.number(result, i));
        }
        return values;
    }

    /**
     * Over one column Thuringia has a sum of 85, 4 sales, a smallest of 5, a largest of 40, an average of 21.25 and
     * 3 distinct cities.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thuringia(Art art) throws Exception {
        String shortQuestion = "Sum, count, extremes, average and cities of Thuringia";
        String longQuestion = """
                For Thuringia, show the Amount, the Sales, the Smallest, the Largest, the Average and the Cities.
                """;
        String typedQuestion = "thuringia sum, count, min, max, avg, cities";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Sales], [Measures].[Smallest], [Measures].[Largest],
                        [Measures].[Average], [Measures].[Cities]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(measuresOf(result)).containsExactly(85.0, 4.0, 5.0, 40.0, 21.25, 3.0);
    }

    /**
     * Over one column Germany has a sum of 165, 5 sales, a smallest of 5, a largest of 80, an average of 33 and 4
     * distinct cities.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germany(Art art) throws Exception {
        String shortQuestion = "Sum, count, extremes, average and cities of Germany";
        String longQuestion = """
                For Germany, show the Amount, the Sales, the Smallest, the Largest, the Average and the Cities.
                """;
        String typedQuestion = "germany sum count min max avg cities";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Sales], [Measures].[Smallest], [Measures].[Largest],
                        [Measures].[Average], [Measures].[Cities]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(measuresOf(result)).containsExactly(165.0, 5.0, 5.0, 80.0, 33.0, 4.0);
    }
}
