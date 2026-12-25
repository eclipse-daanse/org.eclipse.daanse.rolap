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
package org.eclipse.daanse.rolap.itests.worlds.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Timeout;

/**
 * With one thread for the cache and one for SQL, a query of four measures -- a sum, a count, a distinct count and a
 * maximum, loaded apart -- ends in bounded time with the right numbers. Only the relational art loads segments.
 */
@NoQuestion("checks the caches of members and cells")
class OneLoadAtATimeTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Sales", m -> m.aggregator(AggregatorDef.Standard.COUNT).column(sales.columnNamed("amount")))
                .measure("Cities", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("geo_id")))
                .measure("Largest", m -> m.aggregator(AggregatorDef.Standard.MAX).column(sales.columnNamed("amount"))))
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

    /**
     * With one cache thread and one SQL thread, a query of a sum, a count, a distinct count and a maximum ends with
     * the right numbers: Germany 155, 4 sales, 4 cities and a largest of 80, and USA 160.
     */
    @ParameterizedTest
    @EnumSource(value = Art.class, names = "ROLAP")
    @Timeout(120)
    void fourMeasuresUnderOneThread(Art art) throws Exception {
        SmallWorld world = world().config(ConfigConstants.SEGMENT_CACHE_MANAGER_NUMBER_SQL_THREADS, 1)
                .config(ConfigConstants.SEGMENT_CACHE_MANAGER_NUMBER_CACHE_THREADS, 1);
        Result result = ask(world, art, "SELECT {[Measures].[Amount], [Measures].[Sales], [Measures].[Cities],"
                + " [Measures].[Largest]} ON 0, [Geo].[Geo].[Country].Members ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("France", "Germany", "USA");
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(155.0);
        assertThat(SmallWorld.number(result, 1, 1)).isEqualTo(4.0);
        assertThat(SmallWorld.number(result, 2, 1)).isEqualTo(4.0);
        assertThat(SmallWorld.number(result, 3, 1)).isEqualTo(80.0);
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(160.0);
    }
}
