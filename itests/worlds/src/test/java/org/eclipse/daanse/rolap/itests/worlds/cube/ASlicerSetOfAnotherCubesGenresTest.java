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
package org.eclipse.daanse.rolap.itests.worlds.cube;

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
 * In the virtual cube a slicer set of genres, which the staff cube does not know, leaves the headcount empty -- Rock
 * and Jazz without Pop use the genres below their all member -- while the amount sums both, 110. (Rock and Jazz
 * alone would be every genre, which an aggregate reads as the all member.)
 */
@NoQuestion("checks a measure over a dimension its cube does not reach, under a set in the slicer")
class ASlicerSetOfAnotherCubesGenresTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Jazz
            3,Pop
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

    private static Result ask(Art art, SmallWorld world, boolean ignoreUnrelated, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world, ignoreUnrelated))) {
            return open.execute(mdx);
        }
    }

    /** Under a slicer set of Rock and Jazz, which Staff does not know and not ignoring unrelated dimensions,
     * Headcount is empty while Amount sums 30 + 80 = 110.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void headcountEmptyAmountSummed(Art art) throws Exception {
        Result result = ask(art, world(), false, "SELECT {[Measures].[Amount], [Measures].[Headcount]} ON 0 FROM [Shop]"
                + " WHERE {[Genre].[Genre].[Rock], [Genre].[Genre].[Jazz]}");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(110.0);
        assertThat(SmallWorld.number(result, 1)).isNull();
    }
}
