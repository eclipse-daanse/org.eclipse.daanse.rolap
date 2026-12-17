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
package org.eclipse.daanse.rolap.itests.worlds.fun.navigation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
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
 * ValidMeasure reads a measure of Staff, which reaches no genre, with every hierarchy of Genre on its All member, the
 * second hierarchy Era and a slicer member as well: Jena's staff is 5 under Rock, under the era Classic and with
 * Classic in the slicer, where Headcount alone is empty, as Shop draws from Staff without ignoring the dimensions
 * Staff does not reach. Outside a virtual cube it is the value of the measure, Jena's
 * Rock 30.
 */
@NoQuestion("checks ValidMeasure over a dimension the measure does not reach")
class AValidMeasureOverASecondHierarchyTest {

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
                .virtualCube("Shop", v -> v.cube("Sales").cube("Staff", false).dimension("Geo").dimension("Genre")
                        .measure("Sales", "Amount").measure("Staff", "Headcount"))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** ValidMeasure reads Headcount with every hierarchy of Genre on All: for Jena under Rock, under the era
     * Classic, and with Classic in the slicer it is 5 where Headcount alone is empty. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyHierarchyOfTheUnreachedDimension(Art art) throws Exception {
        String with = "WITH MEMBER [Measures].[Valid] AS ValidMeasure([Measures].[Headcount])";
        for (String genre : new String[] {"[Genre].[Genre].[Rock]", "[Genre].[Era].[Classic]"}) {
            Result row = ask(art, with + " SELECT {[Measures].[Headcount], [Measures].[Valid]} ON 0, {(" + genre
                    + ", [Geo].[Geo].[Germany].[Thuringia].[Jena])} ON 1 FROM [Shop]");
            assertThat(Arrays.asList(SmallWorld.number(row, 0, 0), SmallWorld.number(row, 1, 0)))
                    .as(genre).containsExactly(null, 5.0);
        }
        assertThat(SmallWorld.number(ask(art, with + " SELECT {[Measures].[Valid]} ON 0,"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena]} ON 1 FROM [Shop]"
                + " WHERE [Genre].[Era].[Classic]"), 0, 0)).isEqualTo(5.0);
    }

    /** Outside a virtual cube ValidMeasure of Amount is the measure's value: Jena's Rock 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void outsideAVirtualCube(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "WITH MEMBER [Measures].[Valid] AS ValidMeasure([Measures].[Amount])"
                + " SELECT {[Measures].[Valid]} ON 0 FROM [Sales] WHERE ([Genre].[Genre].[Rock],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena])"), 0))
                .isEqualTo(30.0);
    }
}
