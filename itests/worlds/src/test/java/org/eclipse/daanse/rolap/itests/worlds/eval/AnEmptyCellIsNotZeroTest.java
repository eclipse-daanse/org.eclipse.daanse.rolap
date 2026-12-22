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
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A cell without facts is empty, a cell of facts worth 0 is 0: NON EMPTY keeps Weimar's 0, IsEmpty tells them apart,
 * and an empty operand of + counts as nothing (NULL + 1 = 1, as Analysis Services).
 */
class AnEmptyCellIsNotZeroTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 0 (a sale worth nothing), Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,0
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** NON EMPTY keeps Weimar, whose facts are worth 0, beside Erfurt and Jena, and its cell is 0. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nonEmptyKeepsAZero(Art art) throws Exception {
        String shortQuestion = "Amount of every city of Thuringia that has an Amount";
        String longQuestion = """
                Show the Amount of every city of Thuringia that has an Amount.
                """;
        String typedQuestion = "thuringia cities that sold anything, amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       NON EMPTY [Geo].[Geo].[Germany].[Thuringia].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(0.0);
    }

    /** IsEmpty is true for Paris, which has no facts, and false for Weimar's 0; an empty Paris plus one is
     * 1. */
    @NoQuestion("checks an empty cell against a cell of 0")
    @ParameterizedTest
    @EnumSource(Art.class)
    void isEmptyAndPlusOne(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Paris Empty] AS"
                + " IIf(IsEmpty(([Geo].[Geo].[France].[Ile-de-France].[Paris], [Measures].[Amount])), 1, 0)"
                + " MEMBER [Measures].[Weimar Empty] AS"
                + " IIf(IsEmpty(([Geo].[Geo].[Germany].[Thuringia].[Weimar], [Measures].[Amount])), 1, 0)"
                + " MEMBER [Measures].[Paris Plus One] AS"
                + " ([Geo].[Geo].[France].[Ile-de-France].[Paris], [Measures].[Amount]) + 1"
                + " SELECT {[Measures].[Paris Empty], [Measures].[Weimar Empty], [Measures].[Paris Plus One]} ON 0"
                + " FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(1.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(0.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(1.0);
    }
}
