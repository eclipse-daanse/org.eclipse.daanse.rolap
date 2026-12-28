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
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.KPI;
import org.assertj.core.api.Assertions;
import java.util.HashMap;
import java.util.Map;

/**
 * A KPI may name a parent defined after it, and points to that one (City under State under Country); parents that
 * run in a circle refuse the catalog with a problem naming the circle and its path.
 */
@NoQuestion("checks the metadata of the catalog")
class KpiParentsInACircleTest {

    /** Bavaria 100 (Munich 80, Nuremberg 20), Thuringia 75 (Erfurt 40, Jena 30, Weimar 5), Saxony 40. */
    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,Germany,Bavaria,Nuremberg
            6,Germany,Saxony,Leipzig
            7,Germany,Saxony,Dresden
            """;

    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            5,20
            6,25
            7,15
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    /** KPIs City under State under Country, each parent defined after its child; in a circle State is under City. */
    private static CatalogDef shop(SmallWorld world, boolean circle) {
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
                .kpi("City", k -> k.value("[Measures].[Amount]").parent("State"))
                .kpi("State", k -> k.value("[Measures].[Amount]").parent(circle ? "City" : "Country"))
                .kpi("Country", k -> k.value("[Measures].[Amount]")))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world, false))) {
            return open.execute(mdx);
        }
    }

    /** A KPI may name a parent defined after it: City sits under State and State under Country, which has
     * none. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aLaterParent(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world, false))) {
            Cube sales = open.connection().getCatalog().getCubes().get(0);
            Map<String, KPI> kpis = new HashMap<>();
            sales.getKPIs().forEach(k -> kpis.put(k.getName(), k));
            assertThat(kpis.get("City").getParentKpi()).isSameAs(kpis.get("State"));
            assertThat(kpis.get("State").getParentKpi()).isSameAs(kpis.get("Country"));
            assertThat(kpis.get("Country").getParentKpi()).isNull();
        }
    }

    /** Two KPIs naming each other as parent are refused: "the KPIs City, State name each other as parent in a
     * ring". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCircleIsRefused(Art art) throws Exception {
        Assertions.assertThatThrownBy(() -> shop(world(), true)).hasMessageContaining(
                "the KPIs City, State name each other as parent in a ring");
    }
}
