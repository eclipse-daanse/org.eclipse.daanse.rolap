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
package org.eclipse.daanse.rolap.itests.worlds.fun.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The time functions over Year, Quarter and Month: ParallelPeriod finds the same month a year before, Ytd and Qtd the
 * months of the period so far, PeriodsToDate the months of the quarter up to a month, OpeningPeriod and ClosingPeriod
 * the first and last month, LastPeriods the months ending at one.
 */
class TheTimeFunctionsOverJenasMonthsTest {

    static final String TIME = """
            time_id,year,quarter,month_number,month
            202401,2024,Q1,1,January
            202402,2024,Q1,2,February
            202403,2024,Q1,3,March
            202404,2024,Q2,4,April
            202405,2024,Q2,5,May
            202406,2024,Q2,6,June
            202407,2024,Q3,7,July
            202408,2024,Q3,8,August
            202409,2024,Q3,9,September
            202410,2024,Q4,10,October
            202411,2024,Q4,11,November
            202412,2024,Q4,12,December
            202501,2025,Q1,1,January
            202502,2025,Q1,2,February
            202503,2025,Q1,3,March
            202504,2025,Q2,4,April
            202505,2025,Q2,5,May
            202506,2025,Q2,6,June
            202507,2025,Q3,7,July
            202508,2025,Q3,8,August
            202509,2025,Q3,9,September
            202510,2025,Q4,10,October
            202511,2025,Q4,11,November
            202512,2025,Q4,12,December
            """;

    /** Jena's sales: 2024 January 10, April 20, July 40, October 80; 2025 January 15, April 25, July 45. */
    static final String SALES = """
            time_id,amount
            202401,10
            202404,20
            202407,40
            202410,80
            202501,15
            202504,25
            202507,45
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("month_number", ValueKind.INTEGER)
                        .column("month", ValueKind.STRING))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d.time().hierarchy(h -> h.allMember("All Years")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                        .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("year")))
                        .level("Quarter", l -> l.kind(LevelKind.TIME_QUARTERS).column(time.columnNamed("quarter")))
                        .level("Month", l -> l.kind(LevelKind.TIME_MONTHS).columns(new LevelColumns(
                                List.of(time.columnNamed("month_number")), time.columnNamed("month"), null, null,
                                List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** ParallelPeriod one year back from July 2025 is July 2024, 40. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void julyLastYear(Art art) throws Exception {
        String shortQuestion = "Amount of the month one year before July 2025";
        String longQuestion = """
                For the month one year before July 2025, show the Amount.
                """;
        String typedQuestion = "amount july 2024 (a year before july 2025)";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE ParallelPeriod([Time].[Time].[Year], 1, [Time].[Time].[2025].[Q3].[July])
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(40.0);
    }

    /** Ytd at July 2025 is 85 (January to July), Qtd at May 2025 is 25 (April and May), PeriodsToDate over the
     * quarter at August 2025 is 45 (July and August). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearAndTheQuarterSoFar(Art art) throws Exception {
        String shortQuestion = "The year so far to July, the quarter so far to May and to August 2025";
        String longQuestion = """
                Show three calculated values: Ytd, the sum of the Amount from the start of the year up to July 2025;
                Qtd, the sum of the Amount from the start of the quarter up to May 2025; and Ptd, the sum of the Amount
                over the periods to date at the quarter level up to August 2025.
                """;
        String typedQuestion = "ytd july, qtd may and august 2025";
        String mdx = """
                WITH
                    MEMBER [Measures].[Ytd] AS
                        Sum(Ytd([Time].[Time].[2025].[Q3].[July]), [Measures].[Amount])
                    MEMBER [Measures].[Qtd] AS
                        Sum(Qtd([Time].[Time].[2025].[Q2].[May]), [Measures].[Amount])
                    MEMBER [Measures].[Ptd] AS
                        Sum(PeriodsToDate([Time].[Time].[Quarter], [Time].[Time].[2025].[Q3].[August]),
                            [Measures].[Amount])
                SELECT {[Measures].[Ytd], [Measures].[Qtd], [Measures].[Ptd]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).as("January to July 2025").isEqualTo(85.0);
        assertThat(SmallWorld.number(result, 1)).as("April and May 2025").isEqualTo(25.0);
        assertThat(SmallWorld.number(result, 2)).as("July and August 2025").isEqualTo(45.0);
    }

    /** OpeningPeriod of Q2 2024 is April, ClosingPeriod of 2024 is December. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFirstAndTheLastMonth(Art art) throws Exception {
        String shortQuestion = "The opening month of the second quarter and the closing month of 2024, names only";
        String longQuestion = """
                List the opening month of the second quarter of 2024 and the closing month of 2024. Show only the names,
                no values.
                """;
        String typedQuestion = "first month Q2 2024 and last month 2024";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {OpeningPeriod([Time].[Time].[Month], [Time].[Time].[2024].[Q2]),
                        ClosingPeriod([Time].[Time].[Month], [Time].[Time].[2024])} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("April", "December");
    }

    /** LastPeriods(3) ending with February 2025 gives December, January, February, January 2025 being 15. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theLastThreeMonthsCrossTheYear(Art art) throws Exception {
        String shortQuestion = "Amount of the three months ending with February 2025";
        String longQuestion = """
                Show the Amount of the three months ending with February 2025.
                """;
        String typedQuestion = "amount last 3 months to feb 2025";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       LastPeriods(3, [Time].[Time].[2025].[Q1].[February]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("December", "January", "February");
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(15.0);
    }
}
