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
package org.eclipse.daanse.rolap.itests.worlds.fun.navigation;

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
 * Children, FirstChild and LastChild give the children of a member in the order of the hierarchy; Siblings and
 * FirstSibling the children of its parent. Thuringia's cities are Erfurt, Jena and Weimar.
 */
class TheChildrenAndSiblingsOfThuringiaTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Thuringia's Children are Erfurt, Jena and Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void thuringiaHasThreeCities(Art art) throws Exception {
        String shortQuestion = "The cities of Thuringia, names only";
        String longQuestion = """
                List the cities of Thuringia in the order of the geography. Show only the names, no values.
                """;
        String typedQuestion = "thuringia cities?";
        String mdx = """
                SELECT {} ON COLUMNS,
                       [Geo].[Geo].[Germany].[Thuringia].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar");
    }

    /** Thuringia's FirstChild is Erfurt and its LastChild Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFirstAndTheLastChild(Art art) throws Exception {
        String shortQuestion = "The first and the last city of Thuringia, names only";
        String longQuestion = """
                List the first and the last city of Thuringia. Show only the names, no values.
                """;
        String typedQuestion = "first + last thuringia city";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].FirstChild,
                        [Geo].[Geo].[Germany].[Thuringia].LastChild} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Weimar");
    }

    /** Jena's Siblings are the children of its parent, Erfurt, Jena, Weimar, and its FirstSibling is Erfurt. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jenaHasTheSameSiblings(Art art) throws Exception {
        String shortQuestion = "The cities beside Jena, and the first of them, names only";
        String longQuestion = """
                List the cities of the state Jena lies in, Jena included, followed by the first of them. Show only the
                names, no values.
                """;
        String typedQuestion = "jena's neighbour cities and the first one";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Jena].Siblings,
                        [Geo].[Geo].[Germany].[Thuringia].[Jena].FirstSibling} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena", "Weimar", "Erfurt");
    }
}
