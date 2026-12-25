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
import java.util.List;

/**
 * A coarse cell asked after finer cells of only a part -- Jena alone, or 2025 alone -- shows the sum over all of its
 * own member: 2024 is 165 for all cities, not Jena's 15, and not the empty 2025.
 */
@NoQuestion("checks a value rolled up from cached cells")
class ACoarseCellAfterAPartOfItsCellsTest {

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

    /**
     * A coarse cell asked after finer cells of only a part -- Jena alone, or 2025 alone -- is the sum over all
     * cities: 2024 is 165, not Jena's 15.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSumOverAll(Art art) throws Exception {
        String asked = "SELECT {[Measures].[Amount]} ON 0, {[Time].[Time].[2024]} ON 1 FROM [Sales]";
        assertThat(after(art, asked, "SELECT {[Measures].[Amount]} ON 0, {[Time].[Time].[Year].Members} ON 1"
                + " FROM [Sales] WHERE [Geo].[Geo].[Germany].[Thuringia].[Jena]")).containsExactly(165.0);
        assertThat(after(art, asked, "SELECT {[Measures].[Amount]} ON 0, [Geo].[Geo].[City].Members ON 1"
                + " FROM [Sales] WHERE [Time].[Time].[2025]")).containsExactly(165.0);
    }
}
