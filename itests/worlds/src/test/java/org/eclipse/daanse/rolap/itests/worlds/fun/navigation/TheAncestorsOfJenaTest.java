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
 * Parent gives the parent, Ancestor the ancestor on a level or at a distance, Ascendants the member and all its
 * ancestors up to the All member: Jena lies in Thuringia, Thuringia in Germany.
 */
class TheAncestorsOfJenaTest {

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

    /** Jena's Parent is Thuringia, its Ancestor at the Country level and at distance 2 is Germany, and Germany's
     * Parent is the All member. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void parentAndAncestor(Art art) throws Exception {
        String shortQuestion = "What lies above Jena and above Germany, names only";
        String longQuestion = """
                List the place above Jena, the country of Jena, the place two levels above Jena, and the place above
                Germany. Show only the names, no values.
                """;
        String typedQuestion = "parents of jena and germany";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Jena].Parent,
                        Ancestor([Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Country]),
                        Ancestor([Geo].[Geo].[Germany].[Thuringia].[Jena], 2),
                        [Geo].[Geo].[Germany].Parent} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Thuringia", "Germany", "Germany", "All Geo");
    }

    /** Ascendants of Jena gives Jena, Thuringia, Germany and All Geo. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void ascendantsGoUpToTheAllMember(Art art) throws Exception {
        String shortQuestion = "Jena and every place above it, names only";
        String longQuestion = """
                List Jena followed by every place above it, up to the total of the geography. Show only the names, no
                values.
                """;
        String typedQuestion = "jena and all above it";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Ascendants([Geo].[Geo].[Germany].[Thuringia].[Jena]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jena", "Thuringia", "Germany", "All Geo");
    }
}
