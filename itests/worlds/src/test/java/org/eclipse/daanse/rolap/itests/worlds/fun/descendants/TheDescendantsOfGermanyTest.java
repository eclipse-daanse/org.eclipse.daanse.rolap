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
package org.eclipse.daanse.rolap.itests.worlds.fun.descendants;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
 * Descendants gives, by its flag, the members below a member relative to a level in the order of the hierarchy:
 * Germany's cities are Munich, Erfurt, Jena and Weimar; with SELF_AND_BEFORE each state stands before its cities.
 */
class TheDescendantsOfGermanyTest {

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
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .description("Sales, one record per sale, by place from country down to city.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Descendants of Germany down to the City level gives Munich, Erfurt, Jena, Weimar, in the order of the
     * hierarchy. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCitiesOfGermany(Art art) throws Exception {
        String shortQuestion = "The cities of Germany, names only";
        String longQuestion = """
                List the cities of Germany, in the order of the geography. Show only the names, no values.
                """;
        String typedQuestion = "german cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Jena", "Weimar");
    }

    /** With SELF_AND_BEFORE Descendants gives Germany, then each state before its cities: Bavaria, Munich,
     * Thuringia, Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void selfAndBeforeKeepsTheOrderOfTheHierarchy(Art art) throws Exception {
        String shortQuestion = "Germany and every place below it down to the cities, names only";
        String longQuestion = """
                List Germany and every place below it down to the cities, in the order of the geography. Show only the
                names, no values.
                """;
        String typedQuestion = "germany down to city level";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City], SELF_AND_BEFORE) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Germany", "Bavaria", "Munich", "Thuringia",
                "Erfurt", "Jena", "Weimar");
    }

    /** With LEAVES Descendants gives the members of Germany with nothing below them: Munich, Erfurt, Jena,
     * Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theLeavesOfGermany(Art art) throws Exception {
        String shortQuestion = "The places of Germany with nothing below them, names only";
        String longQuestion = """
                List the places of Germany with nothing below them, in the order of the geography. Show only the names,
                no values.
                """;
        String typedQuestion = "bottom-level places in germany";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Descendants([Geo].[Geo].[Germany], , LEAVES) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Jena", "Weimar");
    }
}
