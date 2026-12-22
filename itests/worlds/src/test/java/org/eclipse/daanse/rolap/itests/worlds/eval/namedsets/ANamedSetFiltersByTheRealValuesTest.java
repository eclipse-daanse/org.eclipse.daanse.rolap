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
package org.eclipse.daanse.rolap.itests.worlds.eval.namedsets;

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
 * A named set that filters by the values of a measure takes the real values, also when none was loaded before: the
 * cities above 35 are Munich, Erfurt and Los Angeles, in the order of the level.
 */
class ANamedSetFiltersByTheRealValuesTest {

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

    /** A named set filtering by amount takes the real values: the cities above 35 are Munich, Erfurt and
     * Los Angeles, in the order of the level. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aboveThirtyFive(Art art) throws Exception {
        String shortQuestion = "Amount of the cities above 35";
        String longQuestion = """
                Make a list named Big of the cities whose Amount is greater than 35, and show the Amount of the cities
                of Big.
                """;
        String typedQuestion = "cities over 35 with amount";
        String mdx = """
                WITH
                    SET [Big] AS
                        Filter([Geo].[Geo].[City].Members, [Measures].[Amount] > 35)
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Big] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Los Angeles");
    }

    /** A named TopCount set of two cities holds Los Angeles and Munich, and Count of it is 2. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void rankedInTheSameQuery(Art art) throws Exception {
        String shortQuestion = "The two best cities and how many they are";
        String longQuestion = """
                Make a list named Top2 of the two cities with the highest Amount, the highest first. For the cities of
                Top2 show a calculated value named Places: the number of the places of Top2.
                """;
        String typedQuestion = "best 2 cities + their count";
        String mdx = """
                WITH
                    SET [Top2] AS
                        TopCount([Geo].[Geo].[City].Members, 2, [Measures].[Amount])
                    MEMBER [Measures].[Places] AS
                        Count([Top2])
                SELECT {[Measures].[Places]} ON COLUMNS,
                       [Top2] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(2.0);
    }
}
