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
package org.eclipse.daanse.rolap.itests.worlds.eval.nonempty;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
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
 * A named NonEmptyCrossJoin over the hierarchy the slicer sets is narrowed to the slicer member, as Analysis Services
 * reads a named set over the slicer's own hierarchy:
 * under Erfurt the pairs that sold are Erfurt's Jazz alone, without a slicer all four.
 */
@NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
class ANamedNonEmptyCrossJoinUnderItsSlicerTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            3,Jazz
            """;

    /** Jena Rock 10 and Pop 20, Erfurt Jazz 40, Munich Rock 80; Weimar nothing. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            1,2,20
            2,3,40
            4,1,80
            """;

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

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A named NonEmptyCrossJoin is narrowed to the slicer member: under Erfurt one pair sold, without a
     * slicer four. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void oneUnderErfurtFourWithout(Art art) throws Exception {
        Result result = ask(art, "WITH SET [Sold] AS NonEmptyCrossJoin([Genre].[Genre].[Genre].Members,"
                + " [Geo].[Geo].[City].Members)"
                + " MEMBER [Measures].[Pairs] AS Count([Sold]) SELECT {[Measures].[Pairs]} ON 0 FROM [Sales]"
                + " WHERE [Geo].[Geo].[Germany].[Thuringia].[Erfurt]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(1.0);
        assertThat(SmallWorld.number(ask(art, "WITH SET [Sold] AS NonEmptyCrossJoin([Genre].[Genre].[Genre].Members,"
                + " [Geo].[Geo].[City].Members) MEMBER [Measures].[Pairs] AS Count([Sold])"
                + " SELECT {[Measures].[Pairs]} ON 0 FROM [Sales]"), 0)).isEqualTo(4.0);
    }

    /**
     * The genres of a named NonEmptyCrossJoin over the cities, walked by Generate, are those the slicer's city sold:
     * Jazz under Erfurt, Pop and Rock under Jena, none under Weimar, which sold nothing -- read natively and by the
     * interpreter alike.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theGenresOfTheSlicersCityNativelyAndNot(Art art) throws Exception {
        for (boolean nativeCrossJoin : new boolean[] { true, false }) {
            SmallWorld world = world().config(ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, nativeCrossJoin);
            try (SmallWorld.Opened open = world.open(art, shop(world))) {
                for (String[] city : new String[][] { { "Erfurt", "Jazz" }, { "Jena", "Pop", "Rock" },
                        { "Weimar" } }) {
                    Result result = open.execute("WITH SET [Cities] AS [Geo].[Geo].[City].Members"
                            + " SET [Sold] AS NonEmptyCrossJoin([Genre].[Genre].[Genre].Members, [Cities])"
                            + " SELECT Generate([Sold], {[Genre].[Genre].CurrentMember}) ON 0 FROM [Sales]"
                            + " WHERE [Geo].[Geo].[Germany].[Thuringia].[" + city[0] + "]");
                    assertThat(SmallWorld.names(result, 0)).as("%s, native %s", city[0], nativeCrossJoin)
                            .containsExactly(Arrays.copyOfRange(city, 1, city.length));
                }
            }
        }
    }
}
