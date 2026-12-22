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

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.eclipse.daanse.olap.api.element.NamedSet;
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
 * The cube tells of each named set its name, its folder and the hierarchies it runs over -- Best in Top over the
 * shipping Geo, Routes in no folder over both uses of Geo -- and the sets give their positions: Erfurt and Munich,
 * the best shipping cities, and Thuringia to Bavaria, 10.
 */
class WhatTheCubeSaysOfItsNamedSetsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Shipped from Jena billed to Munich 10, shipped from Munich billed to Munich 20, from Erfurt to Jena 40. */
    static final String SALES = """
            ship_geo,bill_geo,amount
            1,3,10
            3,3,20
            2,1,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("ship_geo", ValueKind.INTEGER).column("bill_geo", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    /** Best sits in the folder Top; Routes, over the two uses of Geo, in no folder. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d
                        .description("Places from country through state down to city, used for shipping and billing.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.description("Sales, one record per sale, by shipping place and billing place.")
                        .dimension("Ship", "Geo",
                        u -> u.description("The shipping place of the sale.")).dimension("Bill", "Geo",
                        u -> u.description("The place where the sale was billed."))
                        .facts(RelationalSource.Table.of(sales))
                        .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                        .join("Bill", UsageJoin.by(sales.columnNamed("bill_geo")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount")))
                        .namedSet("Best", "TopCount([Ship].[Geo].[City].Members, 2, [Measures].[Amount])", "Top")
                        .namedSet("Routes", "{([Ship].[Geo].[Germany].[Thuringia], [Bill].[Geo].[Germany].[Bavaria])}"))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** The cube names its sets Best and Routes, Best in the folder Top over the shipping Geo, Routes in no
     * folder over both the shipping and the billing Geo. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nameFolderHierarchies(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            NamedSet[] sets = open.connection().getCatalog().getCubes().get(0)
                    .getNamedSets();
            Map<String, NamedSet> byName = new TreeMap<>();
            for (NamedSet set : sets) {
                byName.put(set.getName(), set);
            }
            assertThat(byName.keySet()).containsExactly("Best", "Routes");
            assertThat(byName.get("Best").getDisplayFolder()).isEqualTo("Top");
            assertThat(byName.get("Routes").getDisplayFolder()).isNullOrEmpty();
            assertThat(byName.get("Best").getHierarchies()).extracting(h -> h.getUniqueName())
                    .containsExactly("[Ship].[Geo]");
            assertThat(byName.get("Routes").getHierarchies()).extracting(h -> h.getUniqueName())
                    .containsExactly("[Ship].[Geo]", "[Bill].[Geo]");
        }
    }

    /** The set Best on the rows gives Erfurt and Munich. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theBestShippingCities(Art art) throws Exception {
        String shortQuestion = "Amount of the places of the list Best";
        String longQuestion = """
                Show the Amount of the places of the list Best.
                """;
        String typedQuestion = "amount of Best list";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Best] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Munich");
    }

    /** The set Routes gives the one tuple Thuringia to Bavaria, with the amount 10. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theRoutes(Art art) throws Exception {
        String shortQuestion = "Amount of the places of the list Routes";
        String longQuestion = """
                Show the Amount of the places of the list Routes.
                """;
        String typedQuestion = "Routes list amounts";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Routes] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Thuringia", "Bavaria"));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(10.0);
    }
}
