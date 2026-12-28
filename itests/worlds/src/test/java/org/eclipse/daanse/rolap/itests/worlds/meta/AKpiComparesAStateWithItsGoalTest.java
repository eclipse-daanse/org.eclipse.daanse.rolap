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
package org.eclipse.daanse.rolap.itests.worlds.meta;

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
 * A KPI of the cube has a value, a goal and a status; KPIValue, KPIGoal and KPIStatus read them in the cell's
 * context: Thuringia's 75 misses the goal of 100, Germany's 155 reaches it.
 */
@NoQuestion("checks the metadata of the catalog")
class AKpiComparesAStateWithItsGoalTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .kpi("Sales Goal", k -> k.value("[Measures].[Amount]").goal("100")
                        .status("IIf([Measures].[Amount] >= 100, 1, -1)")))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result kpiUnder(Art art, String place) throws Exception {
        return ask(art, "SELECT {KPIValue(\"Sales Goal\"), KPIGoal(\"Sales Goal\"), KPIStatus(\"Sales Goal\")}"
                + " ON 0 FROM [Sales] WHERE " + place);
    }

    /** Under Thuringia the Sales Goal KPI has a value of 30+40+5 = 75 against the goal 100, so its status is -1. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thuringiaMissesTheGoal(Art art) throws Exception {
        Result result = kpiUnder(art, "[Geo].[Geo].[Germany].[Thuringia]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(75.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(100.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(-1.0);
    }

    /** Under Germany the Sales Goal KPI has a value of 30+40+5+80 = 155, which reaches the goal of 100, so its
     * status is 1. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanyReachesIt(Art art) throws Exception {
        Result result = kpiUnder(art, "[Geo].[Geo].[Germany]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(155.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(1.0);
    }
}
