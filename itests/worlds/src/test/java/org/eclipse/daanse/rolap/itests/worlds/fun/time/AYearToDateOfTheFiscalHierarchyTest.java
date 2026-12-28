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
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A time dimension with two hierarchies that have a year: Ytd in the context of a member of the second one gives the
 * periods of that hierarchy up to it -- the fiscal year FY2025 begins in July, so up to its
 * third quarter are three fiscal quarters, nine months of 10.
 */
class AYearToDateOfTheFiscalHierarchyTest {

    /** July 2024 to June 2025: the calendar years 2024 and 2025, the fiscal year FY2025 beginning in July. */
    static final String TIME = """
            time_id,year,quarter,month_number,month,fiscal_year,fiscal_quarter
            202407,2024,Q3,7,July,FY2025,Q1
            202408,2024,Q3,8,August,FY2025,Q1
            202409,2024,Q3,9,September,FY2025,Q1
            202410,2024,Q4,10,October,FY2025,Q2
            202411,2024,Q4,11,November,FY2025,Q2
            202412,2024,Q4,12,December,FY2025,Q2
            202501,2025,Q1,1,January,FY2025,Q3
            202502,2025,Q1,2,February,FY2025,Q3
            202503,2025,Q1,3,March,FY2025,Q3
            202504,2025,Q2,4,April,FY2025,Q4
            202505,2025,Q2,5,May,FY2025,Q4
            202506,2025,Q2,6,June,FY2025,Q4
            """;

    /** Jena sold 10 in every month. */
    static final String SALES = """
            time_id,amount
            202407,10
            202408,10
            202409,10
            202410,10
            202411,10
            202412,10
            202501,10
            202502,10
            202503,10
            202504,10
            202505,10
            202506,10
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("month_number", ValueKind.INTEGER)
                        .column("month", ValueKind.STRING).column("fiscal_year", ValueKind.STRING)
                        .column("fiscal_quarter", ValueKind.STRING))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        LevelColumns month = new LevelColumns(List.of(time.columnNamed("month_number")), time.columnNamed("month"),
                null, null, List.of(), null);
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d.time()
                        .hierarchy("Calendar", h -> h.allMember("All Years")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("year")))
                                .level("Quarter", l -> l.kind(LevelKind.TIME_QUARTERS)
                                        .column(time.columnNamed("quarter")))
                                .level("Month", l -> l.kind(LevelKind.TIME_MONTHS).columns(month)))
                        .hierarchy("Fiscal", h -> h.allMember("All Fiscal Years")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Fiscal Year", l -> l.kind(LevelKind.TIME_YEARS)
                                        .column(time.columnNamed("fiscal_year")))
                                .level("Fiscal Quarter", l -> l.kind(LevelKind.TIME_QUARTERS)
                                        .column(time.columnNamed("fiscal_quarter")))
                                .level("Month", l -> l.kind(LevelKind.TIME_MONTHS).columns(month))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Ytd in the fiscal hierarchy up to the third quarter of FY2025 (which begins in July) gives Q1, Q2, Q3,
     * nine months of 10 = 90. */
    @NoQuestion("checks the year so far in the context of a second time hierarchy")
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFiscalQuartersUpToTheThird(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Ytd] AS Sum(Ytd([Time].[Fiscal].[FY2025].[Q3]),"
                + " [Measures].[Amount]) SELECT {[Measures].[Ytd]} ON 0,"
                + " Generate({[Time].[Fiscal].[FY2025].[Q3]}, Ytd()) ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Q1", "Q2", "Q3");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(90.0);
    }

    /** Ytd of Q2 2025 in the calendar hierarchy gives the calendar quarters Q1 and Q2. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCalendarYearHasItsOwnQuarters(Art art) throws Exception {
        String shortQuestion = "The quarters of 2025 up to the second, in the calendar, names only";
        String longQuestion = """
                List the quarters from the start of the year up to the second quarter of 2025, in the calendar. Show
                only the names, no values.
                """;
        String typedQuestion = "calendar 2025 quarters through Q2";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Ytd([Time].[Calendar].[2025].[Q2]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Q1", "Q2");
    }
}
