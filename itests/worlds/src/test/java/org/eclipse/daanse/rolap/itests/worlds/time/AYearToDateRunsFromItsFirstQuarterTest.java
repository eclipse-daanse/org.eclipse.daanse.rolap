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
package org.eclipse.daanse.rolap.itests.worlds.time;

import static org.assertj.core.api.Assertions.assertThat;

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

/** The year to date of a quarter runs from the first quarter, the SQL way and the memory way. */
class AYearToDateRunsFromItsFirstQuarterTest {

    static final String TIME = """
            quarter_id,the_year,quarter
            1,2024,Q1
            2,2024,Q2
            3,2024,Q3
            4,2024,Q4
            """;

    static final String SALES = """
            quarter_id,amount
            1,10
            2,20
            3,40
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("quarter_id", ValueKind.INTEGER).column("the_year", ValueKind.STRING)
                        .column("quarter", ValueKind.STRING))
                .table("sales", t -> t.column("quarter_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop that sold in each quarter of 2024.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "time", Target.in("Sales", ElementType.DIMENSION, "[Time]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by quarter.")
                .dimension("Time", d -> d.time().description("Year and quarter of a sale.")
                        .hierarchy(h -> h.noAllMember()
                        .rows(RelationalSource.Table.of(time), time.columnNamed("quarter_id"))
                        .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("the_year")))
                        .level("Quarter", l -> l.kind(LevelKind.TIME_QUARTERS).column(time.columnNamed("quarter")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("quarter_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask question) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(question);
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearToTheThirdQuarter(Art art) throws Exception {
        String shortQuestion = "Quarters of 2024 up to the third";
        String longQuestion = """
                List the quarters of 2024 from the first up to the third quarter.
                """;
        String typedQuestion = "2024 ytd quarters to q3";
        String mdx = """
                SELECT Ytd([Time].[Time].[2024].[Q3]) ON COLUMNS
                FROM [Sales]
                """;
        assertThat(SmallWorld.names(ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx)), 0))
                .containsExactly("Q1", "Q2", "Q3");
        String shortQuestion2 = "Periods of 2024 to date at the third quarter";
        String longQuestion2 = """
                List the periods of the year 2024 from its start up to the third quarter.
                """;
        String typedQuestion2 = "periods to date 2024 q3";
        String mdx2 = """
                SELECT PeriodsToDate([Time].[Time].[Year], [Time].[Time].[2024].[Q3]) ON COLUMNS
                FROM [Sales]
                """;
        assertThat(SmallWorld.names(ask(art,
                Ask.of(shortQuestion2, longQuestion2, typedQuestion2, mdx2)), 0))
                .containsExactly("Q1", "Q2", "Q3");
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearSoFarSumsItsQuarters(Art art) throws Exception {
        String shortQuestion = "Amount of 2024 so far at the third quarter";
        String longQuestion = """
                Show the Amount of 2024 from its start up to and including the third quarter.
                """;
        String typedQuestion = "2024 ytd amount q3";
        String mdx = """
                WITH MEMBER [Measures].[So Far] AS 'Sum(Ytd([Time].[Time].CurrentMember), [Measures].[Amount])'
                SELECT {[Measures].[So Far]} ON COLUMNS
                FROM [Sales]
                WHERE [Time].[Time].[2024].[Q3]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(70.0);
    }
}
