/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.itests.worlds.eval;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * With the switch attributeOverwrite on, a member a formula sets overwrites the hierarchies related to it -- related as
 * the hierarchies declare it, not as the rows happen to fall. Each calendar quarter lies in one fiscal year, yet
 * setting the fiscal year leaves the Quarter attribute where it stands; setting the calendar year, above the quarter in
 * the calendar hierarchy, sends it to All; setting a month, under the quarter there, sets the quarter it lies in.
 * Analysis Services answers so (the fiscal year set under a quarter gives the quarter, the calendar year set under
 * Q1 gives the year). Off, as
 * Mondrian, every hierarchy keeps its member.
 *
 * <p>2024 by month: January 10, April 20 (fiscal year 2024), July 40, October 80 (fiscal year 2025, from July).
 */
@NoQuestion("checks the switch attributeOverwrite: which hierarchies are related")
class ARelatedHierarchyIsOneTheHierarchiesDeclareTest {

    static final String TIME = """
            time_id,year,quarter,fiscal_year,month
            1,2024,2024-Q1,2024,January
            2,2024,2024-Q2,2024,April
            3,2024,2024-Q3,2025,July
            4,2024,2024-Q4,2025,October
            """;

    static final String SALES = """
            time_id,amount
            1,10
            2,20
            3,40
            4,80
            """;

    private static SmallWorld world(boolean overwrite) {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("fiscal_year", ValueKind.INTEGER)
                        .column("month", ValueKind.STRING))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES).config(ConfigConstants.ATTRIBUTE_OVERWRITE, overwrite);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d
                        .hierarchy("Calendar", h -> h.allMember("All Periods")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Year", l -> l.column(time.columnNamed("year")))
                                .level("Quarter", l -> l.column(time.columnNamed("quarter")))
                                .level("Month", l -> l.column(time.columnNamed("month"))))
                        .hierarchy("Fiscal", h -> h.allMember("All Fiscal Periods")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Fiscal Year", l -> l.column(time.columnNamed("fiscal_year")))
                                .level("Month", l -> l.column(time.columnNamed("month"))))
                        .hierarchy("Quarter", h -> h.allMember("All Quarters")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Quarter", l -> l.column(time.columnNamed("quarter")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    /** The value of a formula setting the tuple, under the slicer; an empty cell as null. */
    private static Object value(Art art, boolean overwrite, String tuple, String slicer) throws Exception {
        SmallWorld world = world(overwrite);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[X] AS (" + tuple + ", [Measures].[Amount])"
                    + " SELECT {[Measures].[X]} ON 0 FROM [Sales] WHERE " + slicer);
            return SmallWorld.number(result, 0);
        }
    }

    private static final String Q3 = "[Time].[Quarter].[2024-Q3]";

    /** With attributeOverwrite on, setting the fiscal year 2025 leaves the quarter Q3 where it stands, as
     * no hierarchy puts the fiscal year over the quarter: the cell is July's 40. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFiscalYearLeavesTheQuarter(Art art) throws Exception {
        // July lies in fiscal year 2025 and in Q3, but no hierarchy puts the fiscal year over the quarter
        assertThat(value(art, true, "[Time].[Fiscal].[2025]", Q3)).isEqualTo(40.0);
    }

    /** With attributeOverwrite on, setting the calendar year 2024, above the quarter, sends the quarter to
     * All: the cell is the year's 10 + 20 + 40 + 80 = 150. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCalendarYearSendsTheQuarterToAll(Art art) throws Exception {
        assertThat(value(art, true, "[Time].[Calendar].[2024]", Q3)).isEqualTo(150.0);
    }

    /** With attributeOverwrite on, setting the month July sets the quarter it lies in, replacing the
     * slicer's 2024-Q1: the cell is 40. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMonthSetsTheQuarterItLiesIn(Art art) throws Exception {
        // the month is the calendar's and the fiscal hierarchy's, under the quarter in the calendar
        assertThat(value(art, true, "[Time].[Fiscal].[2025].[July]", "[Time].[Quarter].[2024-Q1]")).isEqualTo(40.0);
    }

    /** With attributeOverwrite off every hierarchy keeps its member: the fiscal year 2025 and the calendar
     * year 2024 under Q3 give 40, and July under 2024-Q1 is empty. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void offEveryHierarchyKeepsItsMember(Art art) throws Exception {
        assertThat(value(art, false, "[Time].[Fiscal].[2025]", Q3)).isEqualTo(40.0);
        assertThat(value(art, false, "[Time].[Calendar].[2024]", Q3)).isEqualTo(40.0);
        assertThat(value(art, false, "[Time].[Fiscal].[2025].[July]", "[Time].[Quarter].[2024-Q1]")).isNull();
    }
}
