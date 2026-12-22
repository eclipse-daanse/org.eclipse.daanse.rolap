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
 * Cube Sales with a Geo hierarchy of Country, State and City over four places (Jena, Erfurt, Weimar in Thuringia,
 * Munich in Bavaria) and the measures Amount and Quantity, plus a calculated member Price and a named set Thuringian
 * Cities defined as the children of Thuringia. A named set that the cube defines is known to every query of the cube
 * under its own name, without a WITH clause: it can be used as an axis, which lists Erfurt, Jena and Weimar, and as
 * the argument of a function, where Sum over the set of the Amount gives Thuringia's 75.
 */
class ANamedSetOfTheCubeTest {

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

    /** The cube's named set Thuringian Cities stands on the rows as Erfurt, Jena and Weimar, and its sum is
     * 40 + 30 + 5 = 75. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSetOnAnAxisAndInASum(Art art) throws Exception {
        String shortQuestion = "Total Amount of the places of the list Thuringian Cities";
        String longQuestion = """
                For the places of the list Thuringian Cities, show a calculated value named Total: the sum of the Amount
                over Thuringian Cities.
                """;
        String typedQuestion = "sum amount of the Thuringian Cities list";
        String mdx = """
                WITH
                    MEMBER [Measures].[Total] AS
                        Sum([Thuringian Cities], [Measures].[Amount])
                SELECT {[Measures].[Total]} ON COLUMNS,
                       [Thuringian Cities] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(75.0);
    }
}
