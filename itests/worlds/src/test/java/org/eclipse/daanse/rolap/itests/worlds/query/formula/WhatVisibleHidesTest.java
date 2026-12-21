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
package org.eclipse.daanse.rolap.itests.worlds.query.formula;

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
 * VISIBLE of a calculated member hides it for 0, 0.0, 0.00 and 'false', and keeps it for 1 and 'true' -- the member
 * says so of itself --; a hidden one is in no member list (AddCalculatedMembers, AllMembers), as Analysis Services
 * answers, and still answers when asked by name.
 */
@NoQuestion("checks VISIBLE of a calculated place")
class WhatVisibleHidesTest {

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

    /** VISIBLE = 0, 0.0, 0.00 and 'false' hide a calculated member, while 1 and 'true' keep it visible. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void zeroInEveryFormHides(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[V0] AS 1, VISIBLE = 0"
                + " MEMBER [Measures].[V00] AS 1, VISIBLE = 0.0 MEMBER [Measures].[V000] AS 1, VISIBLE = 0.00"
                + " MEMBER [Measures].[Vfalse] AS 1, VISIBLE = 'false' MEMBER [Measures].[V1] AS 1, VISIBLE = 1"
                + " MEMBER [Measures].[Vtrue] AS 1, VISIBLE = 'true'"
                + " SELECT {[Measures].[V0], [Measures].[V00], [Measures].[V000], [Measures].[Vfalse],"
                + " [Measures].[V1], [Measures].[Vtrue]} ON 0 FROM [Sales]");
        assertThat(result.getAxes()[0].getPositions().stream().map(p -> p.get(0).isVisible()).toList())
                .containsExactly(false, false, false, false, true, true);
    }

    /** A hidden calculated member is in no member list: AddCalculatedMembers and AllMembers of the measures
     * give Amount and Shown only. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void memberListsLeaveTheHiddenOut(Art art) throws Exception {
        // as Analysis Services answers: a hidden calculated member is
        // in no member list, neither the calculated members added to a set nor all members of the measures
        String with = "WITH MEMBER [Measures].[Shown] AS 1, VISIBLE = 1 MEMBER [Measures].[Hidden0] AS 2, VISIBLE = 0"
                + " MEMBER [Measures].[Hidden000] AS 3, VISIBLE = 0.00";
        assertThat(SmallWorld.names(ask(art, with + " SELECT AddCalculatedMembers({[Measures].[Amount]}) ON 0"
                + " FROM [Sales]"), 0)).containsExactly("Amount", "Shown");
        assertThat(SmallWorld.names(ask(art, with + " SELECT [Measures].AllMembers ON 0 FROM [Sales]"), 0))
                .containsExactly("Amount", "Shown");
    }

    /** A hidden member still answers when asked by name: twice the amount, 300. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void hiddenStillAnswers(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Hidden] AS [Measures].[Amount] * 2, VISIBLE = 0.00"
                + " SELECT {[Measures].[Hidden]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(300.0);
    }
}
