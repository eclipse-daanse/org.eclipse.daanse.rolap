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
package org.eclipse.daanse.rolap.itests.worlds.fun.drill;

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
 * DrilldownLevel with a level drills the members at that level -- Germany as a country gets its states, at the
 * state level it has nothing to drill --, without one the deepest level the set holds: Germany with Thuringia gives
 * Thuringia its cities.
 */
class DrilldownLevelToADepthTest {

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

    /** DrilldownLevel at the Country level opens Germany to its states: Germany, Bavaria, Thuringia. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void atTheCountryLevel(Art art) throws Exception {
        String shortQuestion = "Germany opened at the country level, names only";
        String longQuestion = """
                List Germany and open the places of the list at the country level. Show only the names, no values.
                """;
        String typedQuestion = "expand germany at country level";
        String mdx = """
                SELECT {} ON COLUMNS,
                       DrilldownLevel({[Geo].[Geo].[Germany]}, [Geo].[Geo].[Country]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Germany", "Bavaria", "Thuringia");
    }

    /** DrilldownLevel at the State level leaves Germany alone, since it has no member on that level to drill. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void atTheStateLevel(Art art) throws Exception {
        String shortQuestion = "Germany opened at the state level, names only";
        String longQuestion = """
                List Germany and open the places of the list at the state level. Show only the names, no values.
                """;
        String typedQuestion = "germany expanded by state";
        String mdx = """
                SELECT {} ON COLUMNS,
                       DrilldownLevel({[Geo].[Geo].[Germany]}, [Geo].[Geo].[State]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Germany");
    }

    /** DrilldownLevel without a level drills the deepest level the set holds: of Germany and Thuringia only
     * Thuringia opens, to Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void atTheDeepestLevel(Art art) throws Exception {
        String shortQuestion = "Germany and Thuringia, the deepest of them opened, names only";
        String longQuestion = """
                List Germany and Thuringia and open every place of the deepest level of the list. Show only the names,
                no values.
                """;
        String typedQuestion = "germany, thuringia - open the lowest one";
        String mdx = """
                SELECT {} ON COLUMNS,
                       DrilldownLevel({[Geo].[Geo].[Germany], [Geo].[Geo].[Germany].[Thuringia]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1))
                .containsExactly("Germany", "Thuringia", "Erfurt", "Jena", "Weimar");
    }
}
