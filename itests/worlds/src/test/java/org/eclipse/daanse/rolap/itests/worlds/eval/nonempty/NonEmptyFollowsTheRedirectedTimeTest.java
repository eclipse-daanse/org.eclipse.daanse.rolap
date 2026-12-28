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
package org.eclipse.daanse.rolap.itests.worlds.eval.nonempty;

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
import java.util.ArrayList;

/**
 * NON EMPTY keeps a row by the value a calculated measure reads, also when the measure reads another time: the year
 * before keeps every quarter of 2025 -- the fourth too, which sold nothing itself -- with 10, 20, 40 and 80.
 */
class NonEmptyFollowsTheRedirectedTimeTest {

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

    /** NON EMPTY keeps the quarters of 2025 by the value of the year before, so all four stay, the fourth
     * too, with 10, 20, 40 and 80. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearBefore(Art art) throws Exception {
        String shortQuestion = "Amount of the year before for each quarter of 2025";
        String longQuestion = """
                Define a calculated value named YearBefore: the Amount of the quarter one year before it. Show the
                YearBefore of every quarter of 2025 that has a YearBefore.
                """;
        String typedQuestion = "last year's amount by quarter 2025";
        String mdx = """
                WITH
                    MEMBER [Measures].[YearBefore] AS
                        ([Measures].[Amount], ParallelPeriod([Time].[Time].[Year], 1))
                SELECT {[Measures].[YearBefore]} ON COLUMNS,
                       NON EMPTY [Time].[Time].[2025].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Q1", "Q2", "Q3", "Q4");
        assertThat(column(result)).containsExactly(10.0, 20.0, 40.0, 80.0);
    }

    /** The numbers of the first column down the rows. */
    private static List<Double> column(Result result) {
        List<Double> values = new ArrayList<>();
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            values.add(SmallWorld.number(result, 0, row));
        }
        return values;
    }
}
