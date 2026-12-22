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
package org.eclipse.daanse.rolap.itests.worlds.eval;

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
 * Aggregate over a set that names a member twice counts it twice: the duplicate stays, as Analysis Services sums
 * {@code Aggregate({Boats, Garden, Boats})}.
 * Under such a slicer TopCount picks by the doubled value. ROLAP read the set natively as a predicate, which counts
 * it once, and picked other cities.
 *
 * <p>Jena sold Rock for 40, Erfurt Pop for 60, Weimar Pop for 50 and Jazz for 80. Under Rock, Pop and Rock again Jena
 * stands at 80, Erfurt at 60, Weimar at 50.
 */
@NoQuestion("checks an aggregate over a place named twice")
class AnAggregateOfAMemberTwiceCountsItTwiceTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            3,Jazz
            """;

    static final String SALES = """
            geo_id,genre_id,amount
            1,1,40
            2,2,60
            3,2,50
            3,3,80
            """;

    static final String ROCK_POP_ROCK = "WITH MEMBER [Genre].[Genre].[Rock, Pop, Rock] AS"
            + " Aggregate({[Genre].[Genre].[Rock], [Genre].[Genre].[Pop], [Genre].[Genre].[Rock]}) ";

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    /** Under Rock, Pop and Rock again, Erfurt shows its Pop 60, Jena its Rock twice, 2 x 40 = 80, and
     * Weimar its Pop 50 without the Jazz. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCellUnderTheAggregateCountsRockTwice(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute(ROCK_POP_ROCK + "SELECT {[Measures].[Amount]} ON 0,"
                    + " [Geo].[Geo].[City].Members ON 1 FROM [Sales] WHERE [Genre].[Genre].[Rock, Pop, Rock]");
            assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
            assertThat(SmallWorld.number(result, 0, 0)).as("Erfurt, Pop").isEqualTo(60.0);
            assertThat(SmallWorld.number(result, 0, 1)).as("Jena, Rock twice").isEqualTo(80.0);
            assertThat(SmallWorld.number(result, 0, 2)).as("Weimar, Pop without Jazz").isEqualTo(50.0);
        }
    }

    /** TopCount of two cities under that slicer picks Jena (80, Rock twice) and Erfurt (60); counted once
     * Jena would stand at 40 behind Erfurt and Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void topCountPicksByTheDoubledValue(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute(ROCK_POP_ROCK + "SELECT TopCount([Geo].[Geo].[City].Members, 2,"
                    + " [Measures].[Amount]) ON 0 FROM [Sales] WHERE [Genre].[Genre].[Rock, Pop, Rock]");
            // counted once, Jena would stand at 40, behind Erfurt and Weimar
            assertThat(SmallWorld.names(result, 0)).containsExactly("Jena", "Erfurt");
            assertThat(SmallWorld.number(result, 0)).isEqualTo(80.0);
        }
    }
}
