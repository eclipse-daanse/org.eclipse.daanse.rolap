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
package org.eclipse.daanse.rolap.itests.worlds.query.cells;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Cell;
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
 * A cell property that is an expression is worked out in the context of each cell: the format string of Shown is
 * 0.0 for Munich's 80 and 0 for Jena's 30, asked in any order; Jena's cell can be drilled through (ACTION_TYPE 0x100,
 * DRILLTHROUGH_COUNT its one fact), under a stored measure and under a calculated one alike -- as in Mondrian, a
 * calculated measure is well defined --, a cell of a calculated Geo member cannot (0, -1).
 */
@NoQuestion("checks the properties a statement names for a cell")
class APropertyWorkedOutForEachCellTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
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

    /** A format string that is an expression is worked out per cell: Munich's 80 gets 0.0 and Jena's 30
     * gets 0, asked in any order. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachCellItsOwn(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Shown] AS [Measures].[Amount],"
                + " FORMAT_STRING = IIf([Measures].[Amount] > 50, '0.0', '0')"
                + " SELECT {[Measures].[Shown]} ON 0, {[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Bavaria].[Munich]} ON 1 FROM [Sales]");
        Cell jena = result.getCell(new int[] { 0, 0 });
        Cell munich = result.getCell(new int[] { 0, 1 });
        assertThat(munich.getPropertyValue("FORMAT_STRING")).isEqualTo("0.0");
        assertThat(jena.getPropertyValue("FORMAT_STRING")).isEqualTo("0");
        assertThat(munich.getPropertyValue("FORMAT_STRING")).isEqualTo("0.0");
    }

    /** Jena's cell, under a stored and a calculated measure, can be drilled through (ACTION_TYPE 0x100, one
     * fact), while a cell of a calculated Geo member cannot (0 and -1). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void drillableOrNot(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[Twice] AS [Measures].[Amount] * 2"
                    + " MEMBER [Geo].[Geo].[Germany].[Both] AS [Geo].[Geo].[Germany].[Thuringia]"
                    + " + [Geo].[Geo].[Germany].[Bavaria]"
                    + " SELECT {[Measures].[Amount], [Measures].[Twice]} ON 0,"
                    + " {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Both]} ON 1 FROM [Sales]");
            for (int column = 0; column < 2; column++) {
                Cell jena = result.getCell(new int[] { column, 0 });
                assertThat(jena.getPropertyValue("ACTION_TYPE")).isEqualTo(0x100);
                assertThat(((Number) jena.getPropertyValue("DRILLTHROUGH_COUNT")).intValue()).isEqualTo(1);
            }
            Cell both = result.getCell(new int[] { 0, 1 });
            assertThat(both.getPropertyValue("ACTION_TYPE")).isEqualTo(0);
            assertThat(((Number) both.getPropertyValue("DRILLTHROUGH_COUNT")).intValue()).isEqualTo(-1);
        }
    }


}
