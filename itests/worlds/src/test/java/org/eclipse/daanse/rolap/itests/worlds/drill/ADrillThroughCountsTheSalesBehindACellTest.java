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
package org.eclipse.daanse.rolap.itests.worlds.drill;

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

/**
 * Cube Sales with a Geo hierarchy of Country, State and City over six places and the measure Amount; the fact table
 * holds five sales rows: Jena twice (30 and 10), Erfurt 40, Weimar 5 and Munich 80. The drill-through count of a cell
 * is the number of fact rows behind it, and every member of the cell narrows those rows: Jena has 2, its state
 * Thuringia 4 and its country Germany 5.
 */
@NoQuestion("checks which cells drill through and to which rows")
class ADrillThroughCountsTheSalesBehindACellTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30 and 10, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            1,10
            2,40
            3,5
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /**
     * Drilling through a cell reads the fact rows behind its members: Jena has 2 rows, Thuringia 4 and Germany 5.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theRowsBehindJenaThuringiaAndGermany(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            // the rows behind a cell are read while the context is open: ROLAP asks its database
            Result result = open.execute("SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                    + " [Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[Germany]} ON 1 FROM [Sales]");
            assertThat(result.getCell(new int[] { 0, 0 }).getDrillThroughCount()).isEqualTo(2);
            assertThat(result.getCell(new int[] { 0, 1 }).getDrillThroughCount()).isEqualTo(4);
            assertThat(result.getCell(new int[] { 0, 2 }).getDrillThroughCount()).isEqualTo(5);
        }
    }
}
