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
package org.eclipse.daanse.rolap.itests.worlds.fun.branch;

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
import org.assertj.core.api.Assertions;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Branches of another scalar kind give the value of the branch taken (1, a, empty); a condition that is no truth
 * value or a CASE without a branch is refused by the resolution with its message.
 */
@NoQuestion("checks branches of other kinds and the refused forms")
class BranchesOfOtherKindsTest {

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
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** IIf over scalar branches of another kind gives the branch taken: 1, the text "a", and an empty cell for a
     * NULL branch. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theBranchTaken(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[A] AS IIf(1 = 1, 1, 'a')"
                + " MEMBER [Measures].[B] AS IIf(1 = 0, 1, 'a') MEMBER [Measures].[C] AS IIf(1 = 1, NULL, 2)"
                + " SELECT {[Measures].[A], [Measures].[B], [Measures].[C]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(1.0);
        assertThat(SmallWorld.value(result, 1)).isEqualTo("a");
        assertThat(SmallWorld.value(result, 2)).isNull();
    }

    /** CASE without a branch (CASE END, CASE 1 END, CASE ELSE 1 END) and IIf with a text as condition are refused
     * with "No function matches signature". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void refused(Art art) throws Exception {
        for (String formula : new String[] { "CASE END", "CASE 1 END", "CASE ELSE 1 END",
                "IIf('x', 1, 2)" }) {
            Assertions.assertThatThrownBy(() -> ask(art, "WITH MEMBER [Measures].[X] AS " + formula
                    + " SELECT {[Measures].[X]} ON 0 FROM [Sales]"))
                    .hasStackTraceContaining("No function matches signature");
        }
    }
}
