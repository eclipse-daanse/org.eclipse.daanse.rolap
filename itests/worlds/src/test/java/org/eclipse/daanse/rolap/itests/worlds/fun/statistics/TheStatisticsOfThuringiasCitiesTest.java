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
package org.eclipse.daanse.rolap.itests.worlds.fun.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
 * The statistical functions over a set leave empty values out: over Thuringia's cities 30, 40 and 5 the average is
 * 25, the median 30, the sample variance 325; Paris, without sales, does not count in Avg and Count EXCLUDEEMPTY.
 */
class TheStatisticsOfThuringiasCitiesTest {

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
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Over Thuringia's cities 30, 40 and 5: Avg 25, Median 30, Var 325, Max 40, Min 5. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void averageMedianVarianceMaxMin(Art art) throws Exception {
        String shortQuestion = "Average, median, variance, largest and smallest Amount in Thuringia";
        String longQuestion = """
                Show five calculated values: Avg, the average of the Amount over the cities of Thuringia; Median, the
                median of the Amount over the cities of Thuringia; Var, the variance of the Amount over the cities of
                Thuringia; Max, the largest Amount over the cities of Thuringia; and Min, the smallest Amount over the
                cities of Thuringia.
                """;
        String typedQuestion = "thuringia stats: avg median var max min";
        String mdx = """
                WITH
                    MEMBER [Measures].[Avg] AS
                        Avg([Geo].[Geo].[Germany].[Thuringia].Children, [Measures].[Amount])
                    MEMBER [Measures].[Median] AS
                        Median([Geo].[Geo].[Germany].[Thuringia].Children, [Measures].[Amount])
                    MEMBER [Measures].[Var] AS
                        Var([Geo].[Geo].[Germany].[Thuringia].Children, [Measures].[Amount])
                    MEMBER [Measures].[Max] AS
                        Max([Geo].[Geo].[Germany].[Thuringia].Children, [Measures].[Amount])
                    MEMBER [Measures].[Min] AS
                        Min([Geo].[Geo].[Germany].[Thuringia].Children, [Measures].[Amount])
                SELECT {[Measures].[Avg], [Measures].[Median], [Measures].[Var], [Measures].[Max],
                        [Measures].[Min]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(25.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(30.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(325.0);
        assertThat(SmallWorld.number(result, 3)).isEqualTo(40.0);
        assertThat(SmallWorld.number(result, 4)).isEqualTo(5.0);
    }

    /** Of Paris (empty) and Munich (80), Avg is 80, Count EXCLUDEEMPTY is 1 and Count INCLUDEEMPTY is 2. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anEmptyCityCountsForNothing(Art art) throws Exception {
        String shortQuestion = "Average and number of Paris and Munich, with and without the empty";
        String longQuestion = """
                Make a list named Two of Paris and Munich. Show three calculated values: Avg, the average of the Amount
                over Two; Counted, the number of the places of Two with an Amount; and All, the number of the places of
                Two, empty ones included.
                """;
        String typedQuestion = "paris+munich avg and count, empties in/out";
        String mdx = """
                WITH
                    SET [Two] AS
                        {[Geo].[Geo].[France].[Ile-de-France].[Paris], [Geo].[Geo].[Germany].[Bavaria].[Munich]}
                    MEMBER [Measures].[Avg] AS
                        Avg([Two], [Measures].[Amount])
                    MEMBER [Measures].[Counted] AS
                        Count([Two] * {[Measures].[Amount]}, EXCLUDEEMPTY)
                    MEMBER [Measures].[All] AS
                        Count([Two], INCLUDEEMPTY)
                SELECT {[Measures].[Avg], [Measures].[Counted], [Measures].[All]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(80.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(1.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(2.0);
    }
}
