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
package org.eclipse.daanse.rolap.itests.worlds.query.axes;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.Assertions;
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
 * One hierarchy on two independent axes fails the query; two hierarchies of one dimension on two axes are allowed and
 * every cell is their intersection: Jena of the hierarchy Geo against Jena of the hierarchy City is 10, against Munich
 * nothing.
 */
@NoQuestion("fails on purpose: one hierarchy on two axes")
class OneHierarchyOnTwoAxesFailsTest {

    static final String GEO = """
            geo_id,state,city
            1,Thuringia,Jena
            2,Thuringia,Erfurt
            3,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            """;

    /** Jena Rock 10, Erfurt Pop 20, Munich Rock 40. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            2,2,20
            3,1,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("state", ValueKind.STRING)
                        .column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    /** Geo has two hierarchies, Geo (State > City) and City (City alone, a level named as in the first). */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d
                        .hierarchy("Geo", h -> h.allMember("All Geo")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("State", l -> l.column(geo.columnNamed("state")))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("City", h -> h.allMember("All Cities")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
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

    /** The genre hierarchy on two axes, or on an axis and in the slicer, fails with "Hierarchy
     * '[Genre].[Genre]' appears in more than one independent axis". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void genreTwice(Art art) throws Exception {
        for (String query : new String[] {
                "SELECT [Genre].[Genre].Members ON 0, [Genre].[Genre].[Rock] ON 1 FROM [Sales]",
                "SELECT [Genre].[Genre].Members ON 0 FROM [Sales] WHERE [Genre].[Genre].[Rock]" }) {
            Assertions.assertThatThrownBy(() -> ask(art, query))
                    .hasStackTraceContaining("Hierarchy '[Genre].[Genre]' appears in more than one independent axis");
        }
    }

    /** Two hierarchies of one dimension on two axes are allowed and each cell is their intersection: Jena
     * against Jena is 10, against Munich nothing. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void twoHierarchiesOfGeo(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Geo].[City].[Jena], [Geo].[City].[Munich]} ON 0,"
                + " {[Geo].[Geo].[Thuringia].[Jena]} ON 1 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(10.0);
        assertThat(SmallWorld.number(result, 1, 0)).isNull();
    }
}
