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
package org.eclipse.daanse.rolap.itests.worlds.query.axes;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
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
 * A hierarchy may stand on one axis only: on two axes, or on an axis and in the slicer, validation fails naming it as
 * [Geo].[Geo]; inside a formula (an Aggregate in a calculated member) beside an axis of the same hierarchy it is
 * allowed (Germany 150 beside Thuringia 70).
 */
@NoQuestion("fails on purpose: one hierarchy on two axes")
class OneHierarchyOnTwoAxesTest {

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

    /** A hierarchy on two axes, or on an axis and in the slicer, fails validation naming '[Geo].[Geo]'. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void onTwoAxes(Art art) throws Exception {
        Assertions.assertThatThrownBy(() -> ask(art, "SELECT"
                + " [Geo].[Geo].[Germany].Children ON 0, {[Geo].[Geo].[Germany]} ON 1"
                + " FROM [Sales]"))
                .hasStackTraceContaining("Hierarchy '[Geo].[Geo]' appears in more than one independent axis.");
        Assertions.assertThatThrownBy(() -> ask(art, "SELECT"
                + " [Geo].[Geo].[Germany].Children ON 0 FROM [Sales] WHERE [Geo].[Geo].[Germany]"))
                .hasStackTraceContaining("Hierarchy '[Geo].[Geo]' appears in more than one independent axis.");
    }

    /** Inside a formula, an Aggregate over the same hierarchy as an axis is allowed: Germany 150 beside
     * Thuringia 70. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void insideAFormula(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Whole] AS Aggregate({[Geo].[Geo].[Germany]},"
                + " [Measures].[Amount])"
                + " SELECT {[Measures].[Amount], [Measures].[Whole]} ON 0, {[Geo].[Geo].[Germany].[Thuringia]} ON 1"
                + " FROM [Sales]");
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 1, 0)))
                .containsExactly(70.0, 150.0);
    }
}
