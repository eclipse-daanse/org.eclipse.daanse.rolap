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
 * A cell of the virtual cube at a stored measure of a base cube is drillable, its rows come from that base cube and
 * stand at the cell's members: Jena's headcount drills to Jena's one staff row, Munich's amount to its one sale.
 */
@NoQuestion("checks which cells drill through and to which rows")
class ADrillThroughOfAVirtualCubesCellTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Jazz
            """;

    /** Jena sold Rock for 30, Munich Jazz for 80. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,30
            2,2,80
            """;

    /** Jena has a staff of 5, Munich of 12; staff has no genre. */
    static final String STAFF = """
            geo_id,headcount
            1,5
            2,12
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER))
                .table("staff", t -> t.column("geo_id", ValueKind.INTEGER).column("headcount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES).csv("staff", STAFF);
    }

    private static CatalogDef shop(SmallWorld world, boolean ignoreUnrelated) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.description("Where the shop stands, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of what was sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .cube("Sales", c -> c.description("Sales of the shops, one record per sale, by place and genre.")
                        .dimension("Geo").dimension("Genre").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount"))))
                .cube("Staff", c -> c.description("Staff of the shops, one record per place, by place.")
                        .dimension("Geo").facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .measure("Headcount", m -> m.description("Number of people on the staff, summed.")
                                .column(staff.columnNamed("headcount"))))
                .virtualCube("Shop", v -> v.description("Sales and staff of the shops together, by place and genre.")
                        .cube("Sales").cube("Staff", ignoreUnrelated).dimension("Geo")
                        .dimension("Genre").measure("Sales", "Amount").measure("Staff", "Headcount"))
                .build();
    }


    /**
     * A cell of the virtual cube at a stored measure is drillable and its rows come from the base cube: Jena's
     * headcount drills to 1 staff row, Munich's amount to its 1 sale.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void staffAndSales(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world, true))) {
            Result result = open.execute("SELECT {[Measures].[Headcount], [Measures].[Amount]} ON 0,"
                    + " {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Bavaria].[Munich]}"
                    + " ON 1 FROM [Shop]");
            assertThat(result.getCell(new int[] { 0, 0 }).canDrillThrough()).isTrue();
            assertThat(result.getCell(new int[] { 0, 0 }).getDrillThroughCount()).isEqualTo(1);
            assertThat(result.getCell(new int[] { 1, 1 }).getDrillThroughCount()).isEqualTo(1);
        }
    }
}
