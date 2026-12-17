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
 * Order with BDESC sorts flat by the value, TopCount and BottomCount pick the n largest and smallest, Rank gives the
 * position in a set, with a value expression the position by that value.
 */
class OrderAndTopCountOfTheCitiesTest {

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

    /** Order with BDESC sorts Germany's cities flat by Amount: Munich (80), Erfurt (40), Jena (30), Weimar (5). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanysCitiesByAmount(Art art) throws Exception {
        String shortQuestion = "Cities of Germany by Amount, largest first, names only";
        String longQuestion = """
                List the cities of Germany sorted by Amount from the largest to the smallest regardless of country and
                state. Show only the names, no values.
                """;
        String typedQuestion = "german cities ranked by amount";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Order(Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]),
                             [Measures].[Amount], BDESC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Jena", "Weimar");
    }

    /** TopCount of two gives Los Angeles and Munich, BottomCount of one over Thuringia gives Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theTwoBestAndTheWorstCity(Art art) throws Exception {
        String shortQuestion = "The two best cities and the weakest city of Thuringia, names only";
        String longQuestion = """
                List the two cities with the highest Amount, the highest first, followed by the city of Thuringia with
                the lowest Amount. Show only the names, no values.
                """;
        String typedQuestion = "best 2 cities plus worst in thuringia";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {TopCount([Geo].[Geo].[City].Members, 2, [Measures].[Amount]),
                        BottomCount([Geo].[Geo].[Germany].[Thuringia].Children, 1, [Measures].[Amount])} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich", "Weimar");
    }

    /** Rank of Jena in Thuringia's cities ordered by Amount is 2, and the Rank by the Amount value gives 2 as
     * well (Erfurt 40, Jena 30). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jenaIsSecondInThuringia(Art art) throws Exception {
        String shortQuestion = "Position and rank of Jena among the cities of Thuringia";
        String longQuestion = """
                Show two calculated values: In Order, the position of Jena in the cities of Thuringia sorted by Amount
                from the largest to the smallest regardless of country and state, and By Amount, the rank of Jena by
                Amount among the cities of Thuringia.
                """;
        String typedQuestion = "where does jena stand in thuringia";
        String mdx = """
                WITH
                    MEMBER [Measures].[In Order] AS
                        Rank([Geo].[Geo].[Germany].[Thuringia].[Jena],
                             Order([Geo].[Geo].[Germany].[Thuringia].Children, [Measures].[Amount], BDESC))
                    MEMBER [Measures].[By Amount] AS
                        Rank([Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].Children,
                             [Measures].[Amount])
                SELECT {[Measures].[In Order], [Measures].[By Amount]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(2.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(2.0);
    }
}
