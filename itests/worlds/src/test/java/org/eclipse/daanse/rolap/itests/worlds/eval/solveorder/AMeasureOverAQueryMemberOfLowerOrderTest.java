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

import org.assertj.core.api.Assertions;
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
 * In ABSOLUTE mode a query member of low solve order naming a cube member of high one, crossed with a cube measure of
 * middle order: the measure wins and works over the query member's values, Thuringia's 75 of 315, by every way the
 * query member names it (directly, in IIf, by StrToMember, through a second query member).
 */
@NoQuestion("checks the solve order of a measure over a place of lower order")
class AMeasureOverAQueryMemberOfLowerOrderTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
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
                .calculatedMember("Top", "Aggregate([Geo].[Geo].[Germany].[Thuringia].Children)",
                        m -> m.hierarchy("[Geo].[Geo]").solveOrder(10))
                .calculatedMember("Share", "[Measures].[Amount] / ([Measures].[Amount], [Geo].[Geo].[All Geo])",
                        m -> m.solveOrder(5)))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The measure of middle solve order wins over a query member of low order naming a cube member and
     * works over its values: each of the four ways of naming Thuringia gives the share 75 / 315. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyWay(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Geo].[Geo].[Direct] AS [Geo].[Geo].[Top], SOLVE_ORDER = 1"
                + " MEMBER [Geo].[Geo].[Branch] AS IIf(1 = 1, [Geo].[Geo].[Top], NULL), SOLVE_ORDER = 1"
                + " MEMBER [Geo].[Geo].[ByName] AS StrToMember(\"[Geo].[Geo].[Top]\"), SOLVE_ORDER = 1"
                + " MEMBER [Geo].[Geo].[Chain] AS [Geo].[Geo].[Direct], SOLVE_ORDER = 1"
                + " SELECT {[Measures].[Share]} ON 0, {[Geo].[Geo].[Direct], [Geo].[Geo].[Branch],"
                + " [Geo].[Geo].[ByName],"
                + " [Geo].[Geo].[Chain]} ON 1 FROM [Sales]");
        for (int row = 0; row < 4; row++) {
            assertThat(SmallWorld.number(result, 0, row)).isCloseTo(75.0 / 315.0,
                    Assertions.within(1e-9));
        }
    }
}
