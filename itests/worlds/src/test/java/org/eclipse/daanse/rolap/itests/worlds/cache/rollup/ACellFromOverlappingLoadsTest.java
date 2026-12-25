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
package org.eclipse.daanse.rolap.itests.worlds.cache.rollup;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A year and its quarters asked after loads of months that overlap (April in two of them), are complete only
 * together, or stand per city: each month counts once, whatever the order of the loads -- 2024 is 165, its quarters
 * 33 and 132 -- and 2025, without facts, stays empty.
 */
@NoQuestion("checks a value rolled up from cached cells")
class ACellFromOverlappingLoadsTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 1, 2, 4, 8 and Erfurt 10, 20, 40, 80 in January, February, April and May 2024; 2025 nothing. */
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
            """;

    static final String TIME = """
            time_id,year,quarter,month
            1,2024,Q1,Jan
            2,2024,Q1,Feb
            3,2024,Q2,Apr
            4,2024,Q2,May
            5,2025,Q1,Jan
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
                .dimension("Time", d -> d.hierarchy(h -> h.allMember("All Time")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                        .level("Year", l -> l.column(time.columnNamed("year")))
                        .level("Quarter", l -> l.column(time.columnNamed("quarter")))
                        .level("Month", l -> l.column(time.columnNamed("month")))))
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


    /** The amounts of the rows of {@code mdx}, after the queries {@code before} on the same connection. */
    private static List<Double> after(Art art, String mdx, String... before) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            for (String query : before) {
                open.execute(query);
            }
            Result result = open.execute(mdx);
            List<Double> amounts = new ArrayList<>();
            for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
                amounts.add(SmallWorld.number(result, 0, row));
            }
            return amounts;
        }
    }

    private static final String ASKED = "SELECT {[Measures].[Amount]} ON 0, {[Time].[Time].[2024],"
            + " [Time].[Time].[2024].[Q1], [Time].[Time].[2024].[Q2], [Time].[Time].[2025]} ON 1 FROM [Sales]";
    private static final String[] LOADS = {
            "SELECT {[Measures].[Amount]} ON 0, {[Time].[Time].[2024].[Q1].[Jan], [Time].[Time].[2024].[Q1].[Feb],"
                    + " [Time].[Time].[2024].[Q2].[Apr]} ON 1 FROM [Sales]",
            "SELECT {[Measures].[Amount]} ON 0, {[Time].[Time].[2024].[Q2].[Apr], [Time].[Time].[2024].[Q2].[May]}"
                    + " ON 1 FROM [Sales]",
            "SELECT {[Measures].[Amount]} ON 0, CrossJoin({[Time].[Time].[2024].[Q2].[May]},"
                    + " [Geo].[Geo].[City].Members) ON 1 FROM [Sales]" };

    /**
     * Loads of months that overlap (April in two of them) count each month once in any of the six orders: 2024 is
     * 165, its quarters 33 and 132, and 2025 stays empty.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void inEveryOrder(Art art) throws Exception {
        List<Double> cold = after(art, ASKED);
        assertThat(cold).containsExactly(165.0, 33.0, 132.0, null);
        int[][] orders = { { 0, 1, 2 }, { 0, 2, 1 }, { 1, 0, 2 }, { 1, 2, 0 }, { 2, 0, 1 }, { 2, 1, 0 } };
        for (int[] order : orders) {
            assertThat(after(art, ASKED, LOADS[order[0]], LOADS[order[1]], LOADS[order[2]]))
                    .as("loads %s", Arrays.toString(order)).isEqualTo(cold);
        }
    }
}
