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
 * Cube Sales with the dimensions Geo (City) and Genre (Rock, Pop, Jazz) and the measure Amount: Jena sold Rock 10 and
 * Pop 20, Erfurt Jazz 40, Munich Rock 80, Weimar nothing. The axes of a query are ordered by their number, not by the
 * order in which they are written: a query that writes axis 1 before axis 0 gives the same tuples and the same cells
 * as the one written in natural order, for a measure against genres, a crossing of the measure with genres against a
 * country, and the genre members of the hierarchy. With the genres on axis 0 the measure on axis 1, Jazz, Pop and Rock
 * come across and Rock reads 90 (10 + 80).
 */
@NoQuestion("checks how the axes of a statement are written and read: axes written out of order")
class TheAxesAreOrderedByTheirNumberTest {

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

    /** Writing axis 1 before axis 0 gives the same positions and cells as the natural order, for three
     * forms. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void rowsWrittenFirst(Art art) throws Exception {
        for (String[] form : new String[][] {
                { "[Genre].[Genre].[Genre].Members", "{[Measures].[Amount]}" },
                { "CrossJoin({[Measures].[Amount]}, [Genre].[Genre].[Genre].Members)", "{[Geo].[Geo].[Germany]}" },
                { "[Genre].[Genre].Members", "{[Measures].[Amount]}" } }) {
            Result reversed = ask(art, "SELECT " + form[1] + " ON 1, " + form[0] + " ON 0 FROM [Sales]");
            Result natural = ask(art, "SELECT " + form[0] + " ON 0, " + form[1] + " ON 1 FROM [Sales]");
            assertThat(SmallWorld.tuples(reversed, 0)).isEqualTo(SmallWorld.tuples(natural, 0));
            assertThat(SmallWorld.tuples(reversed, 1)).isEqualTo(SmallWorld.tuples(natural, 1));
            for (int column = 0; column < natural.getAxes()[0].getPositions().size(); column++) {
                assertThat(SmallWorld.number(reversed, column, 0)).isEqualTo(SmallWorld.number(natural, column, 0));
            }
        }
    }

    /** With the measure written on axis 1 first, the genres run across as Jazz, Pop, Rock and Rock is 90. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void rockIs90(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 1, [Genre].[Genre].[Genre].Members ON 0 FROM"
                + " [Sales]");
        assertThat(SmallWorld.names(result, 0)).containsExactly("Jazz", "Pop", "Rock");
        assertThat(SmallWorld.number(result, 2, 0)).isEqualTo(90.0);
    }
}
