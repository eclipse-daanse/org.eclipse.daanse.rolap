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

import java.util.List;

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
 * NON EMPTY CrossJoin of the cities with the genres gives the same tuples whichever form names the cities: the children
 * of Thuringia, its descendants at the city level or one step down -- Erfurt Jazz, Jena Pop, Jena Rock. The same forms
 * without Jena, as an Except, leave Erfurt Jazz.
 */
@NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
class EveryFormOfTheCitiesCrossesAlikeTest {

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

    /** The children of Thuringia, its descendants at the city level and its descendants one step down all
     * cross with the genres to the same tuples: Erfurt Jazz, Jena Pop, Jena Rock. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void threeForms(Art art) throws Exception {
        for (String cities : List.of("[Geo].[Geo].[Germany].[Thuringia].Children",
                "Descendants([Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[City])",
                "Descendants([Geo].[Geo].[Germany].[Thuringia], 1)")) {
            Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, NON EMPTY CrossJoin(" + cities + ","
                    + " [Genre].[Genre].[Genre].Members) ON 1 FROM [Sales]");
            assertThat(SmallWorld.tuples(result, 1)).as(cities).containsExactly(List.of("Erfurt", "Jazz"),
                    List.of("Jena", "Pop"), List.of("Jena", "Rock"));
        }
    }

    /** The cities but Jena, in every form, leave Erfurt's Jazz alone. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCitiesButJena(Art art) throws Exception {
        String jena = "{[Geo].[Geo].[Germany].[Thuringia].[Jena]}";
        for (String cities : List.of(
                "Except(Descendants([Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[City]), " + jena + ")",
                "Except([Geo].[Geo].[Germany].[Thuringia].Children, " + jena + ")",
                "Except({[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}, "
                        + jena + ")")) {
            Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, NON EMPTY CrossJoin(" + cities + ","
                    + " [Genre].[Genre].[Genre].Members) ON 1 FROM [Sales]");
            assertThat(SmallWorld.tuples(result, 1)).as(cities).containsExactly(List.of("Erfurt", "Jazz"));
        }
    }
}
