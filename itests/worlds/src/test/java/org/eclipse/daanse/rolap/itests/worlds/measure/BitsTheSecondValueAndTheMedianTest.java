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
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Cube Sales with a Geo hierarchy over six places and five measures over the amount column, each with a different
 * aggregator; Erfurt has three sales, 5, 3 and 6. The bitwise aggregators give And 0, Or 7 and Xor 0 over these three
 * values, the nth-value aggregator for the second value in ascending order gives 5, and the continuous percentile
 * at 0.5, the median, gives 5.
 */
class BitsTheSecondValueAndTheMedianTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Erfurt's three sales: 5, 3 and 6. */
    static final String SALES = """
            geo_id,amount
            2,5
            2,3
            2,6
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
                .measure("And", m -> m.column(sales.columnNamed("amount"))
                        .aggregator(new AggregatorDef.BitAgg(AggregatorDef.BitAgg.Operation.AND, false)))
                .measure("Or", m -> m.column(sales.columnNamed("amount"))
                        .aggregator(new AggregatorDef.BitAgg(AggregatorDef.BitAgg.Operation.OR, false)))
                .measure("Xor", m -> m.column(sales.columnNamed("amount"))
                        .aggregator(new AggregatorDef.BitAgg(AggregatorDef.BitAgg.Operation.XOR, false)))
                .measure("Second", m -> m.column(sales.columnNamed("amount")).aggregator(new AggregatorDef.NthValue(2,
                        false, List.of(OrderedColumnDef.ascending(sales.columnNamed("amount"))))))
                .measure("Median", m -> m.column(sales.columnNamed("amount")).aggregator(new AggregatorDef.Percentile(
                        0.5, true, OrderedColumnDef.ascending(sales.columnNamed("amount"))))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /**
     * Over Erfurt's sales 5, 3 and 6 the bitwise AND is 0, OR 7 and XOR 0, the second value in ascending order is 5
     * and the median is 5.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void erfurt(Art art) throws Exception {
        String shortQuestion = "And, Or, Xor, Second and Median of Erfurt";
        String longQuestion = """
                For Erfurt, show the And, the Or, the Xor, the Second and the Median.
                """;
        String typedQuestion = "erfurt and/or/xor/second/median values";
        String mdx = """
                SELECT {[Measures].[And], [Measures].[Or], [Measures].[Xor], [Measures].[Second],
                        [Measures].[Median]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia].[Erfurt]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        List<Double> values = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            values.add(SmallWorld.number(result, i));
        }
        assertThat(values).containsExactly(0.0, 7.0, 0.0, 5.0, 5.0);
    }
}
