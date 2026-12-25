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
package org.eclipse.daanse.rolap.itests.worlds.cache;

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
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.element.Cube;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Four threads ask known queries over Sales and the virtual cube Shop twelve rounds each, and between the rounds a
 * fifth forgets, in turn, the measures of Sales, those of Shop and the whole cache: no thread waits for ever, none
 * fails, and every answer is the one a single thread gets (Thuringia 70 and Bavaria 80 sold, a staff of 5 and 12).
 */
@NoQuestion("checks the caches of members and cells")
class ReadersBesideForgettersTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena sold for 30, Erfurt for 40, Munich for 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,80
            """;

    /** Jena has a staff of 5, Munich of 12. */
    static final String STAFF = """
            geo_id,headcount
            1,5
            3,12
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER))
                .table("staff", t -> t.column("geo_id", ValueKind.INTEGER).column("headcount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES).csv("staff", STAFF);
    }

    /** Sales and Staff share Geo; the virtual cube Shop draws from both. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.description("Where the shop stands, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.description("Sales of the shops, one record per sale, by place.")
                        .dimension("Geo").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount"))))
                .cube("Staff", c -> c.description("Staff of the shops, one record per place, by place.")
                        .dimension("Geo").facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .measure("Headcount", m -> m.description("Number of people on the staff, summed.")
                                .column(staff.columnNamed("headcount"))))
                .virtualCube("Shop", v -> v.description("Sales and staff of the shops together, by place.")
                        .cube("Sales").cube("Staff").dimension("Geo")
                        .measure("Sales", "Amount").measure("Staff", "Headcount"))
                .build();
    }

    /**
     * Four threads query Sales and the virtual cube Shop twelve rounds while a fifth flushes the measures of each
     * cube and then the catalog: none fails and every answer is the single-thread one -- Bavaria 80, Thuringia 70,
     * staff 12 and 5.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyAnswerAsAlone(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String sales = "SELECT {[Measures].[Amount]} ON 0, [Geo].[Geo].[Germany].Children ON 1 FROM [Sales]";
            String shop = "SELECT {[Measures].[Amount], [Measures].[Headcount]} ON 0, [Geo].[Geo].[Germany].Children"
                    + " ON 1 FROM [Shop]";
            // the forgetter acts between the rounds: a flush that meets a load still in
            // flight may fail the query waiting for it (as Mondrian's loader does)
            CyclicBarrier roundDone = new CyclicBarrier(5);
            CyclicBarrier forgotten = new CyclicBarrier(5);
            ExecutorService pool = Executors.newFixedThreadPool(5);
            try {
                List<Future<?>> threads = new ArrayList<>();
                for (int thread = 0; thread < 4; thread++) {
                    threads.add(pool.submit(() -> {
                        for (int round = 0; round < 12; round++) {
                            Connection connection = open.connection();
                            Result one = connection.execute(connection.parseQuery(sales));
                            assertThat(List.of(SmallWorld.number(one, 0, 0), SmallWorld.number(one, 0, 1)))
                                    .containsExactly(80.0, 70.0);
                            Result two = connection.execute(connection.parseQuery(shop));
                            assertThat(Arrays.asList(SmallWorld.number(two, 0, 0),
                                    SmallWorld.number(two, 1, 0), SmallWorld.number(two, 0, 1),
                                    SmallWorld.number(two, 1, 1)))
                                    .containsExactly(80.0, 12.0, 70.0, 5.0);
                            roundDone.await(1, TimeUnit.MINUTES);
                            forgotten.await(1, TimeUnit.MINUTES);
                        }
                        return null;
                    }));
                }
                threads.add(pool.submit(() -> {
                    for (int round = 0; round < 12; round++) {
                        roundDone.await(1, TimeUnit.MINUTES);
                        Connection connection = open.connection();
                        CacheControl control = connection.getCacheControl(null);
                        List<Cube> cubes =
                                connection.getCatalog().getCubes();
                        switch (round % 3) {
                            case 0 -> control.flush(control.createMeasuresRegion(cubes.stream()
                                    .filter(c -> c.getName().equals("Sales")).findFirst().orElseThrow()));
                            case 1 -> control.flush(control.createMeasuresRegion(cubes.stream()
                                    .filter(c -> c.getName().equals("Shop")).findFirst().orElseThrow()));
                            default -> control.flushSchemaCache();
                        }
                        forgotten.await(1, TimeUnit.MINUTES);
                    }
                    return null;
                }));
                for (Future<?> thread : threads) {
                    thread.get(2, TimeUnit.MINUTES);
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }
}
