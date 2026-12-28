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
import java.util.List;

/**
 * A KPI of a virtual cube whose value and trend are calculated measures over a measure of each base cube: the cube
 * carries the KPI with those expressions, KPIValue adds Amount and Headcount in the current context (Jena 35, Munich
 * 92, Erfurt 40 without staff) and KPITrend subtracts them (Jena 25).
 */
@NoQuestion("checks the metadata of the catalog")
class AKpiOfAVirtualCubeOverBothCubesTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Rock and Pop are of the classic era, Jazz is older. */
    static final String GENRE = """
            genre_id,genre,era
            1,Rock,Classic
            2,Pop,Classic
            3,Jazz,Early
            """;

    /** Jena sold Rock for 30, Erfurt Pop for 40, Munich Jazz for 80. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,30
            2,2,40
            3,3,80
            """;

    /** Jena has a staff of 5, Munich of 12; staff has no genre. */
    static final String STAFF = """
            geo_id,headcount
            1,5
            3,12
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING)
                        .column("era", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER))
                .table("staff", t -> t.column("geo_id", ValueKind.INTEGER).column("headcount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES).csv("staff", STAFF);
    }

    /** Genre has two hierarchies over its rows: Genre and Era. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d
                        .hierarchy("Genre", h -> h.allMember("All Genres")
                                .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                                .level("Genre", l -> l.column(genre.columnNamed("genre"))))
                        .hierarchy("Era", h -> h.allMember("All Eras")
                                .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                                .level("Era", l -> l.column(genre.columnNamed("era")))))
                .cube("Sales", c -> c.dimension("Geo").dimension("Genre").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                        .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .cube("Staff", c -> c.dimension("Geo").facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .measure("Headcount", m -> m.column(staff.columnNamed("headcount"))))
                .virtualCube("Shop", v -> v.cube("Sales").cube("Staff").dimension("Geo").dimension("Genre")
                        .measure("Sales", "Amount").measure("Staff", "Headcount")
                        .calculatedMember("Activity", "[Measures].[Amount] + [Measures].[Headcount]")
                        .calculatedMember("Gap", "[Measures].[Amount] - [Measures].[Headcount]")
                        .kpi("Activity", k -> k.value("[Measures].[Activity]").trend("[Measures].[Gap]")))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A KPI of a virtual cube combines both cubes in the cell's context: Jena 30 + staff 5 = 35 (trend 30-5 =
     * 25), Munich 80+12 = 92, Erfurt 40 with no staff figure. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void valueAndTrendInContext(Art art) throws Exception {
        Result result = ask(art, "SELECT {KPIValue(\"Activity\"), KPITrend(\"Activity\")} ON 0,"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} ON 1 FROM [Shop]");
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1),
                SmallWorld.number(result, 0, 2))).containsExactly(35.0, 92.0, 40.0);
        assertThat(SmallWorld.number(result, 1, 0)).isEqualTo(25.0);
    }

    /** The virtual cube Shop lists the KPI Activity, with the value [Measures].[Activity] and the trend
     * [Measures].[Gap]. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCubeCarriesTheKpi(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Cube shop = open.connection().getCatalog().getCubes().stream()
                    .filter(c -> c.getName().equals("Shop")).findFirst().orElseThrow();
            assertThat(shop.getKPIs()).extracting(k -> k.getName()).containsExactly("Activity");
            assertThat(shop.getKPIs().get(0).getValue()).isEqualTo("[Measures].[Activity]");
            assertThat(shop.getKPIs().get(0).getTrend()).isEqualTo("[Measures].[Gap]");
        }
    }
}
