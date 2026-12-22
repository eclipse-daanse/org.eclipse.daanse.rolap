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
package org.eclipse.daanse.rolap.itests.worlds.eval;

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
 * A calculated measure the cube defines is worked out in each cell from the measures there: the price of Jena is
 * 30 / 3 = 10, of Thuringia 75 / 6 = 12.5 -- the ratio of the sums, not the sum of the ratios.
 */
class ACalculatedMeasureOfTheCubeTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    /** Jena sold 3 for 30, Erfurt 2 for 40, Weimar 1 for 5, Munich 4 for 80. */
    static final String SALES = """
            geo_id,amount,quantity
            1,30,3
            2,40,2
            3,5,1
            4,80,4
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("quantity", ValueKind.INTEGER)))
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
                .measure("Quantity", m -> m.column(sales.columnNamed("quantity")))
                .calculatedMember("Price", "[Measures].[Amount] / [Measures].[Quantity]")
                .namedSet("Thuringian Cities", "[Geo].[Geo].[Germany].[Thuringia].Children"))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A calculated Price of the cube is worked out in each cell from the sums there: Jena gives 30 / 3 =
     * 10 and Thuringia 75 / 6 = 12.5, the ratio of the sums and not the sum of the ratios. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thePriceOfJenaAndOfThuringia(Art art) throws Exception {
        String shortQuestion = "Price of Jena and of Thuringia";
        String longQuestion = """
                Show the Price of Jena and of Thuringia.
                """;
        String typedQuestion = "price for jena and for thuringia";
        String mdx = """
                SELECT {[Measures].[Price]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(10.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(12.5);
    }
}
