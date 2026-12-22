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
package org.eclipse.daanse.rolap.itests.worlds.eval.solveorder;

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
 * Absolute solve order: of two calculated members crossing in a cell the one with the higher solve order gives the
 * value. [Plus] adds one to the amount, [Diff] takes Erfurt from Jena: Plus over Diff reads (30 - 120) + 1 = -89,
 * Diff over Plus reads 31 - 121 = -90; a negative solve order loses against zero.
 */
@NoQuestion("checks the absolute solve order, a mode of the server")
class TheHigherSolveOrderWinsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 120, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,120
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .calculatedMember("Plus", "[Measures].[Amount] + 1"))
                .build();
    }

    private static Result ask(Art art, String mode, String mdx) throws Exception {
        SmallWorld world = world().config(ConfigConstants.SOLVE_ORDER_MODE, mode);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** With absolute solve order, Plus beats a Diff of -10 and reads (30 - 120) + 1 = -89. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void plusWinsOverANegativeDiff(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "ABSOLUTE", "WITH MEMBER [Geo].[Geo].[Diff] AS"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena] - [Geo].[Geo].[Germany].[Thuringia].[Erfurt],"
                + " SOLVE_ORDER = -10"
                + " SELECT {[Measures].[Plus]} ON 0, {[Geo].[Geo].[Diff]} ON 1 FROM [Sales]"), 0, 0)).isEqualTo(-89.0);
    }

    /** With absolute solve order, Diff of 10 beats Plus and reads (30 + 1) - (120 + 1) = -90. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void diffWinsWithAHigherOne(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "ABSOLUTE", "WITH MEMBER [Geo].[Geo].[Diff] AS"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena] - [Geo].[Geo].[Germany].[Thuringia].[Erfurt],"
                + " SOLVE_ORDER = 10"
                + " SELECT {[Measures].[Plus]} ON 0, {[Geo].[Geo].[Diff]} ON 1 FROM [Sales]"), 0, 0)).isEqualTo(-90.0);
    }
}
