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
package org.eclipse.daanse.rolap.itests.worlds.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.eclipse.daanse.olap.api.result.Position;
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
 * One axis and a slicer of a tuple of two members, a measure among them: the result has one axis, the slicer axis
 * one position of both members in their order (Amount, Rock), and the cells read under it (Thuringia 10, Bavaria 80);
 * on a crossing axis position i holds the members of the i-th tuple and cell i its value.
 */
@NoQuestion("checks the result as an object")
class TheSlicerAxisOfATupleTest {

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

    /** A WHERE with Amount and Rock gives one slicer position (Amount, Rock) and only the one axis; Thuringia
     * shows 10 and Bavaria 80.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSlicerAxis(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[Germany].[Bavaria]}"
                + " ON 0 FROM [Sales]"
                + " WHERE ([Measures].[Amount], [Genre].[Genre].[Rock])");
        assertThat(result.getAxes()).hasSize(1);
        List<Position> slicer = result.getSlicerAxis().getPositions();
        assertThat(slicer).hasSize(1);
        assertThat(slicer.get(0)).extracting(m -> m.getName()).containsExactly("Amount", "Rock");
        assertThat(List.of(SmallWorld.number(result, 0), SmallWorld.number(result, 1)))
                .containsExactly(10.0, 80.0);
    }

    /** Crossing Thuringia and Bavaria with Rock and Pop gives four tuples in that order with 10, 20, 80 and an
     * empty cell for Bavaria Pop.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCrossingAxis(Art art) throws Exception {
        Result result = ask(art, "SELECT CrossJoin({[Geo].[Geo].[Germany].[Thuringia],"
                + " [Geo].[Geo].[Germany].[Bavaria]}, {[Genre].[Genre].[Rock], [Genre].[Genre].[Pop]})"
                + " ON 0 FROM [Sales]");
        assertThat(SmallWorld.tuples(result, 0)).containsExactly(List.of("Thuringia", "Rock"),
                List.of("Thuringia", "Pop"), List.of("Bavaria", "Rock"),
                List.of("Bavaria", "Pop"));
        assertThat(Arrays.asList(SmallWorld.number(result, 0), SmallWorld.number(result, 1),
                SmallWorld.number(result, 2), SmallWorld.number(result, 3))).containsExactly(10.0, 20.0, 80.0, null);
    }
}
