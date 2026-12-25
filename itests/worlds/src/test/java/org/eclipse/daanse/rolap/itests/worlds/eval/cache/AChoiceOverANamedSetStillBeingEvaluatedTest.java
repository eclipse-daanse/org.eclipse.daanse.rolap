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
package org.eclipse.daanse.rolap.itests.worlds.eval.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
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
import java.util.List;

/**
 * A slicer member aggregates the top share of the ancestors of a day, keyed by an Aggregate over a named NonEmpty set,
 * and that set reads the slicer: while the set is being evaluated a reader gets its empty stand-in, every key is empty
 * and the top share is the day alone. Such a choice must not be kept: the year and all weeks win, and the customers of
 * 2024 are three (Anna, Ben, Clara), of Q1 two, of Q2 two -- not the one customer of the day.
 */
@NoQuestion("checks the caches of the evaluation")
class AChoiceOverANamedSetStillBeingEvaluatedTest {

    /** 2024: Q1 holds week 1 (days 1 and 2), Q2 holds week 20 (days 1 and 2). */
    static final String TIME = """
            time_id,year,quarter,week,day
            1,2024,Q1,1,1
            2,2024,Q1,1,2
            3,2024,Q2,20,1
            4,2024,Q2,20,2
            """;

    /** Anna and Ben buy in week 1, Clara on the first day of week 20, Anna on its second; cost 10 per sale. */
    static final String SALES = """
            time_id,customer,cost
            1,Anna,10
            2,Ben,10
            3,Clara,10
            4,Anna,10
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("week", ValueKind.INTEGER)
                        .column("day", ValueKind.INTEGER))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("customer", ValueKind.STRING)
                        .column("cost", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    /** Time has two hierarchies over the same rows: Time (Year > Quarter) and Weekly (Year > Week > Day). */
    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d
                        .hierarchy("Time", h -> h.allMember("All Periods")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Year", l -> l.column(time.columnNamed("year")))
                                .level("Quarter", l -> l.column(time.columnNamed("quarter"))))
                        .hierarchy("Weekly", h -> h.allMember("All Weeks")
                                .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                .level("Year", l -> l.column(time.columnNamed("year")))
                                .level("Week", l -> l.column(time.columnNamed("week")))
                                .level("Day", l -> l.column(time.columnNamed("day")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Customers", m -> m.column(sales.columnNamed("customer"))
                        .aggregator(AggregatorDef.Standard.DISTINCT_COUNT))
                .measure("Cost", m -> m.column(sales.columnNamed("cost"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The choice made while the set is still being evaluated is not kept: the year and all weeks win, and
     * the customers are three for 2024 and two each for Q1 and Q2, not the day's one. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearAndAllWeeksWin(Art art) throws Exception {
        String with = "WITH SET [Year] AS NonEmpty({[Time].[Time].[2024]}, {[Measures].[Customers]})"
                + " MEMBER [Time].[Weekly].[Top] AS Aggregate(TopPercent(Ascendants([Time].[Weekly].[2024].[20].[1]),"
                + " 84, Aggregate([Year], [Measures].[Cost])))";
        assertThat(SmallWorld.number(ask(art, with + " SELECT {[Measures].[Customers]} ON 0 FROM [Sales]"
                + " WHERE [Time].[Weekly].[Top]"), 0)).isEqualTo(3.0);
        Result quarters = ask(art, with + " SELECT {[Measures].[Customers]} ON 0, {[Time].[Time].[2024].[Q1],"
                + " [Time].[Time].[2024].[Q2]} ON 1 FROM [Sales] WHERE [Time].[Weekly].[Top]");
        assertThat(List.of(SmallWorld.number(quarters, 0, 0), SmallWorld.number(quarters, 0, 1)))
                .containsExactly(2.0, 2.0);
    }
}
