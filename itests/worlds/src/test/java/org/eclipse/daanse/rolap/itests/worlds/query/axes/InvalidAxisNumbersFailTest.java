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
 * A query whose axis numbers are not valid fails before it is evaluated: a gap names the missing axis, two axes of
 * the same number are a duplicate, an expression or a decimal after ON is a syntax error.
 */
@NoQuestion("fails on purpose: axis numbers that are not valid")
class InvalidAxisNumbersFailTest {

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

    /** Axes 1 and 2 without 0 fail with "Axis 0 (COLUMNS) is missing", and ON 0 beside ON COLUMNS fails
     * with "Duplicate axis name 'COLUMNS'". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aGapAndADuplicate(Art art) throws Exception {
        Assertions.assertThatThrownBy(() -> ask(art,
                "SELECT {[Measures].[Amount]} ON 1, [Genre].[Genre].[Genre].Members ON 2 FROM"
                        + " [Sales]")).hasStackTraceContaining("Axis 0 (COLUMNS) is missing");
        Assertions.assertThatThrownBy(() -> ask(art,
                "SELECT {[Measures].[Amount]} ON 0, [Genre].[Genre].[Genre].Members ON COLUMNS FROM [Sales]"))
                .hasStackTraceContaining("Duplicate axis name 'COLUMNS'");
    }

    /** An expression (0 + 1) or a decimal 0.4 after ON is a syntax error: "Failed to parse query". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anExpressionOrADecimalAfterOn(Art art) throws Exception {
        for (String axis : new String[] { "(0 + 1)", "0.4" }) {
            Assertions.assertThatThrownBy(() -> ask(art,
                    "SELECT {[Measures].[Amount]} ON 0, [Genre].[Genre].[Genre].Members ON " + axis + " FROM"
                            + " [Sales]")).hasStackTraceContaining("Failed to parse query");
        }
    }
}
