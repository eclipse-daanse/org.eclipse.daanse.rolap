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
 * YTD and ParallelPeriod without a member read the period before under a calculated slicer that aggregates cities:
 * April 2024 for Jena and Erfurt together is 42 so far in the year, and January (the month a quarter before) 10.
 */
class YearToDateUnderAnAggregatedSlicerTest {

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
            """;

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            4,Germany,Bavaria,Munich
            """;

    /** 2024: Jena January 10 and April 20, Erfurt February 5 and April 7, Munich March 100. */
    static final String SALES = """
            time_id,geo_id,amount
            202401,1,10
            202404,1,20
            202402,2,5
            202404,2,7
            202403,4,100
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("month_number", ValueKind.INTEGER)
                        .column("month", ValueKind.STRING))
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("geo_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d.time().hierarchy(h -> h.allMember("All Years")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                        .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("year")))
                        .level("Quarter", l -> l.kind(LevelKind.TIME_QUARTERS).column(time.columnNamed("quarter")))
                        .level("Month", l -> l.kind(LevelKind.TIME_MONTHS).columns(new LevelColumns(
                                List.of(time.columnNamed("month_number")), time.columnNamed("month"), null, null,
                                List.of(), null)))))
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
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

    /** Under a slicer aggregating Jena and Erfurt, April 2024 is 42 so far in the year, and ParallelPeriod
     * without a member reads January, 10. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void soFarAndAQuarterBefore(Art art) throws Exception {
        String shortQuestion = "Year so far and a quarter before for April 2024, Jena and Erfurt combined";
        String longQuestion = """
                Define a place named East that combines Jena and Erfurt. For East, show for April 2024 two calculated
                values: SoFar, the sum of the Amount from the start of the year up to that month, and Before, the Amount
                of the month one quarter before it.
                """;
        String typedQuestion = "jena+erfurt april 2024: ytd and a quarter earlier";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[East] AS
                        Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                   [Geo].[Geo].[Germany].[Thuringia].[Erfurt]})
                    MEMBER [Measures].[SoFar] AS
                        Sum(YTD(), [Measures].[Amount])
                    MEMBER [Measures].[Before] AS
                        ([Measures].[Amount], ParallelPeriod())
                SELECT {[Measures].[SoFar], [Measures].[Before]} ON COLUMNS,
                       {[Time].[Time].[2024].[Q2].[April]} ON ROWS
                FROM [Sales]
                WHERE [Geo].[Geo].[East]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(42.0);
        assertThat(SmallWorld.number(result, 1, 0)).isEqualTo(10.0);
    }
}
