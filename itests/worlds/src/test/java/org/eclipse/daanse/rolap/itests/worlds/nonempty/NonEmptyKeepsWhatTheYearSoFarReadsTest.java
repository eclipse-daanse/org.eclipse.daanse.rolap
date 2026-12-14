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
package org.eclipse.daanse.rolap.itests.worlds.nonempty;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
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
 * NON EMPTY keeps a tuple by the value of the measure on the columns, also where that measure navigates time, the SQL
 * way and the memory way.
 */
class NonEmptyKeepsWhatTheYearSoFarReadsTest {

    static final String TIME = """
            quarter_id,the_year,quarter
            1,2024,Q1
            2,2024,Q2
            3,2024,Q3
            4,2024,Q4
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Jazz
            """;

    static final String SALES = """
            quarter_id,genre_id,amount
            1,1,10
            2,2,20
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("quarter_id", ValueKind.INTEGER).column("the_year", ValueKind.STRING)
                        .column("quarter", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("quarter_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A record shop that sold Rock in the first quarter of 2024 and Jazz in the second.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "time", Target.in("Sales", ElementType.DIMENSION, "[Time]"))
                        .imports(SmallWorld.VOCABULARY, "genre", Target.in("Sales", ElementType.DIMENSION, "[Genre]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by quarter and genre.")
                .dimension("Time", d -> d.time().description("Year and quarter of a sale.")
                        .hierarchy(h -> h.noAllMember()
                        .rows(RelationalSource.Table.of(time), time.columnNamed("quarter_id"))
                        .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("the_year")))
                        .level("Quarter", l -> l.kind(LevelKind.TIME_QUARTERS).column(time.columnNamed("quarter")))))
                .dimension("Genre", d -> d.description("The genre of the record sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("quarter_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void everyQuarterOfTheYearSoFarStays(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount so far in the year, per genre and quarter";
            String longQuestion = """
                    For every genre and every quarter that has sales, show the Amount of the year up to that quarter.
                    """;
            String typedQuestion = "ytd amount by genre quarter non empty";
            String mdx = """
                    WITH MEMBER [Measures].[So Far] AS
                        'Sum(PeriodsToDate([Time].[Time].[Year], [Time].[Time].CurrentMember), [Measures].[Amount])'
                    SELECT {[Measures].[So Far]} ON COLUMNS,
                           NON EMPTY CrossJoin([Genre].[Genre].[Genre].Members, [Time].[Time].[Quarter].Members) ON ROWS
                    FROM [Sales]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            List<List<String>> rows = result.getAxes()[1].getPositions().stream()
                    .map(p -> p.stream().map(m -> m.getName()).toList()).toList();
            assertThat(rows).containsExactly(List.of("Jazz", "Q2"), List.of("Jazz", "Q3"), List.of("Jazz", "Q4"),
                    List.of("Rock", "Q1"), List.of("Rock", "Q2"), List.of("Rock", "Q3"), List.of("Rock", "Q4"));
            assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(20.0);
            assertThat(SmallWorld.number(result, 0, 6)).isEqualTo(10.0);
        }
    }
}
