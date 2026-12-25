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
package org.eclipse.daanse.rolap.itests.worlds.eval.expressioncache;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Two cached running sums, Cache(Sum(PeriodsToDate(..))) for the year and the quarter, under a slicer of Jena and
 * Erfurt: the grid is the same with the expression cache on and off -- 11, 22, 44, 88 a month, 11, 33, 77, 165 since
 * the year began, 11, 33, 44, 132 since the quarter began.
 */
@NoQuestion("checks the cache of expressions")
class TheExpressionCacheChangesNoCellTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 1, 2, 4, 8 and Erfurt 10, 20, 40, 80 in January, February, April and May; Munich 100 in January. */
    static final String SALES = """
            geo_id,time_id,amount
            1,1,1
            1,2,2
            1,3,4
            1,4,8
            2,1,10
            2,2,20
            2,3,40
            2,4,80
            4,1,100
            """;

    static final String TIME = """
            time_id,year,quarter,month
            1,2024,Q1,01
            2,2024,Q1,02
            3,2024,Q2,04
            4,2024,Q2,05
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("month", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("time_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES)
                .csv("time", TIME);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        TableDef time = world.table("time");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .dimension("Time", d -> d.time().hierarchy(h -> h.allMember("All Time")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                        .level("Year", l -> l.column(time.columnNamed("year")).kind(LevelKind.TIME_YEARS))
                        .level("Quarter", l -> l.column(time.columnNamed("quarter")).kind(LevelKind.TIME_QUARTERS))
                        .level("Month", l -> l.column(time.columnNamed("month")).kind(LevelKind.TIME_MONTHS))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The messages of the failure, cause after cause, or "ran" when the statement ran. */
    private static String failure(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            open.execute(mdx);
            return "ran";
        } catch (RuntimeException e) {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                messages.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage()).append('\n');
            }
            return messages.toString();
        }
    }

    private static void sameGrid(Art art, boolean expressionCache) throws Exception {
        SmallWorld world = world().config(ConfigConstants.ENABLE_EXP_CACHE, expressionCache);
        Result result = ask(world, art, "WITH"
                + " MEMBER [Measures].[Ytd] AS Cache(Sum(PeriodsToDate([Time].[Time].[Year]), [Measures].[Amount]))"
                + " MEMBER [Measures].[Qtd] AS Cache(Sum(PeriodsToDate([Time].[Time].[Quarter]), [Measures].[Amount]))"
                + " SELECT {[Measures].[Amount], [Measures].[Ytd], [Measures].[Qtd]} ON 0,"
                + " [Time].[Time].[Month].Members ON 1 FROM [Sales]"
                + " WHERE {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}");
        assertThat(SmallWorld.names(result, 1)).containsExactly("01", "02", "04", "05");
        double[][] expected = { { 11, 11, 11 }, { 22, 33, 33 }, { 44, 77, 44 }, { 88, 165, 132 } };
        for (int row = 0; row < expected.length; row++) {
            for (int column = 0; column < 3; column++) {
                assertThat(SmallWorld.number(result, column, row)).as("row %d column %d", row, column)
                        .isEqualTo(expected[row][column]);
            }
        }
    }

    /** With the expression cache on, the running sums under a slicer of Jena and Erfurt give 11, 22, 44, 88
     * a month, 11, 33, 77, 165 since the year began and 11, 33, 44, 132 since the quarter began. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withTheExpressionCache(Art art) throws Exception {
        sameGrid(art, true);
    }

    /** With the expression cache off the same grid results as with it. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutTheExpressionCache(Art art) throws Exception {
        sameGrid(art, false);
    }
}
