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
package org.eclipse.daanse.rolap.itests.worlds.eval.namedsets;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A named filter set is worked out under the whole slicer: under Jena and Erfurt only Jazz sold more than 30 (Rock
 * 10, Pop 20, Jazz 40); without a slicer Rock's 90 passes too.
 */
class ANamedFilterUnderASlicerSetTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A named filter set is worked out under the whole slicer: under Jena and Erfurt only Jazz (40) is
     * above 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void underTheSlicer(Art art) throws Exception {
        String shortQuestion = "Genres with an Amount above 30, for Jena and Erfurt together";
        String longQuestion = """
                Make a list named Big of the genres whose Amount is greater than 30. For Jena and Erfurt together, list
                Big as columns.
                """;
        String typedQuestion = "genres above 30 in jena+erfurt";
        String mdx = """
                WITH
                    SET [Big] AS
                        Filter([Genre].[Genre].[Genre].Members, [Measures].[Amount] > 30)
                SELECT [Big] ON COLUMNS
                FROM [Sales]
                WHERE {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 0)).containsExactly("Jazz");
    }

    /** Without a slicer the named filter set keeps Jazz and Rock, whose 90 is above 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutASlicer(Art art) throws Exception {
        String shortQuestion = "Genres with an Amount above 30";
        String longQuestion = """
                Make a list named Big of the genres whose Amount is greater than 30. List Big as columns.
                """;
        String typedQuestion = "big genres, over 30";
        String mdx = """
                WITH
                    SET [Big] AS
                        Filter([Genre].[Genre].[Genre].Members, [Measures].[Amount] > 30)
                SELECT [Big] ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 0)).containsExactly("Jazz", "Rock");
    }
}
