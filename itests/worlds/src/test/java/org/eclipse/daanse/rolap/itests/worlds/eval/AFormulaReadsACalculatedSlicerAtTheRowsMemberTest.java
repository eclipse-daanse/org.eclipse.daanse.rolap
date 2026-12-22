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

import java.util.List;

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
 * With attributeOverwrite on, a calculated member of the Calendar hierarchy in the slicer -- a set of quarters stands for
 * one, as does a member that aggregates the year -- is worked out at the member the rows name on the sister hierarchy
 * Months, also when a calculated measure reads it: putting Calendar back to its default before the calculated member's
 * formula is the engine's step, not a member a formula sets, and overwrites nothing. A measure that only names Amount
 * shows what Amount shows.
 *
 * <p>2024 by month: January 10, April 20, July 40, October 80; the rows show July.
 */
@NoQuestion("checks the switch attributeOverwrite: a calculated slicer read at the row")
class AFormulaReadsACalculatedSlicerAtTheRowsMemberTest {

    static final String TIME = """
            time_id,year,quarter,month
            1,2024,2024-Q1,January
            2,2024,2024-Q2,April
            3,2024,2024-Q3,July
            4,2024,2024-Q4,October
            """;

    static final String SALES = """
            time_id,amount
            1,10
            2,20
            3,40
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("month", ValueKind.STRING))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES).config(ConfigConstants.ATTRIBUTE_OVERWRITE, true);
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
                        .hierarchy("Months", h -> h.allMember("All Months")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Year", l -> l.column(time.columnNamed("year")))
                                .level("Month", l -> l.column(time.columnNamed("month")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    /** The cells of the alias, the doubled measure and Amount at July. */
    private static List<Double> julyCells(Art art, String with, String slicer) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[Alias] AS [Measures].[Amount]"
                    + " MEMBER [Measures].[Twice] AS [Measures].[Amount] * 2" + with
                    + " SELECT {[Measures].[Alias], [Measures].[Twice], [Measures].[Amount]} ON 0,"
                    + " {[Time].[Months].[2024].[July]} ON 1 FROM [Sales] WHERE " + slicer);
            return List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 1, 0),
                    SmallWorld.number(result, 2, 0));
        }
    }

    /** Under a slicer of two quarters standing for a calculated member, the cells at the row July read 40,
     * 80 and 40: the calculated member is worked out at the month the rows name, also through a calculated
     * measure. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void underASetOfQuartersTheMeasureReadsJuly(Art art) throws Exception {
        assertThat(julyCells(art, "", "{[Time].[Calendar].[2024].[2024-Q3], [Time].[Calendar].[2024].[2024-Q4]}"))
                .containsExactly(40.0, 80.0, 40.0);
    }

    /** Under a slicer member that aggregates the year the cells at the row July read 40, 80 and 40, the
     * same as under the set of quarters. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void underAMemberThatAggregatesTheYearTheMeasureReadsJuly(Art art) throws Exception {
        assertThat(julyCells(art, " MEMBER [Time].[Calendar].[Year 2024] AS Aggregate({[Time].[Calendar].[2024]})",
                "([Time].[Calendar].[Year 2024])")).containsExactly(40.0, 80.0, 40.0);
    }
}
