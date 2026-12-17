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
 * A calculated measure that joins stored measures with arithmetic and constants is drillable and reads the rows of
 * the stored one: amount less one at Jena stands on Jena's two sales. A formula that moves the context names no rows.
 */
@NoQuestion("checks which cells drill through and to which rows")
class ACalculationOfStoredMeasuresDrillsTest {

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
     * A calculated measure of stored measures, constants and arithmetic is drillable and reads the rows of the
     * stored one: Net at Jena stands on Jena's two sales.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void amountLessOne(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[Net] AS CoalesceEmpty([Measures].[Amount], 0) - 1"
                    + " SELECT {[Measures].[Net]} ON 0, {[Geo].[Geo].[Germany].[Thuringia].[Jena]} ON 1 FROM [Sales]");
            assertThat(result.getCell(new int[] { 0, 0 }).canDrillThrough()).isTrue();
            assertThat(result.getCell(new int[] { 0, 0 }).getDrillThroughCount()).isEqualTo(2);
        }
    }

    /** A formula that moves the context -- the amount of Jena's parent -- names no rows: its cell is not drillable. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theAmountOfTheParentIsNotDrillable(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[Above] AS"
                    + " ([Measures].[Amount], [Geo].[Geo].CurrentMember.Parent)"
                    + " SELECT {[Measures].[Above]} ON 0, {[Geo].[Geo].[Germany].[Thuringia].[Jena]} ON 1 FROM [Sales]");
            assertThat(result.getCell(new int[] { 0, 0 }).canDrillThrough()).isFalse();
        }
    }
}
