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
 * Two calculated members of the same solve order crossing in a cell: the formula of the hierarchy defined first wins,
 * the measures -- so the price of Jena and Erfurt together is the ratio of their sums, 70 / 5 = 14.
 */
class ATieOfSolveOrdersGoesToTheMeasuresTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena sold 3 for 30, Erfurt 2 for 40, Munich 4 for 80. */
    static final String SALES = """
            geo_id,amount,quantity
            1,30,3
            2,40,2
            3,80,4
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
                .measure("Quantity", m -> m.column(sales.columnNamed("quantity"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** With equal solve orders the measure's formula wins the cell: the price of Jena plus Erfurt is the
     * ratio of the sums, 70 / 5 = 14. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theRatioOfTheSums(Art art) throws Exception {
        String shortQuestion = "Amount per Quantity for Jena and Erfurt together";
        String longQuestion = """
                Define a calculated value named Price: the Amount divided by the Quantity. Define a place named Two:
                Jena plus Erfurt. For Two, show the Price.
                """;
        String typedQuestion = "price of jena plus erfurt";
        String mdx = """
                WITH
                    MEMBER [Measures].[Price] AS
                        [Measures].[Amount] / [Measures].[Quantity]
                    MEMBER [Geo].[Geo].[Two] AS
                        [Geo].[Geo].[Germany].[Thuringia].[Jena] + [Geo].[Geo].[Germany].[Thuringia].[Erfurt]
                SELECT {[Measures].[Price]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Two]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(14.0);
    }
}
