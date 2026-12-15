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
package org.eclipse.daanse.rolap.itests.worlds.fun.set;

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
 * Union keeps each element once at its first place, Except the elements of the first set not in the second, Intersect
 * the common ones in the order of the first; Filter keeps the cities above a value in the order of the level.
 */
class TheSetAlgebraOfTheCitiesTest {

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
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Union of two pairs gives Jena, Erfurt, Munich once each; Except of Thuringia's children without Jena gives
     * Erfurt, Weimar; Intersect gives Jena in the order of the first set. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void unionExceptIntersect(Art art) throws Exception {
        String shortQuestion = "Two groups of cities joined, Thuringia without Jena, and a common part, names only";
        String longQuestion = """
                List three groups one after the other: Jena and Erfurt joined with Erfurt and Munich, each city once;
                the cities of Thuringia without Jena; and the cities of Thuringia that are also among Jena and Munich.
                Show only the names, no values.
                """;
        String typedQuestion = "city set ops: union, thuringia minus jena, overlap";
        String mdx = """
                SELECT {} ON COLUMNS,
                       {Union({[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},
                              {[Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich]}),
                        Except([Geo].[Geo].[Germany].[Thuringia].Children,
                               {[Geo].[Geo].[Germany].[Thuringia].[Jena]}),
                        Intersect([Geo].[Geo].[Germany].[Thuringia].Children,
                                  {[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                   [Geo].[Geo].[Germany].[Bavaria].[Munich]})} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jena", "Erfurt", "Munich", "Erfurt", "Weimar",
                "Jena");
    }

    /** Filter by Amount > 35 keeps Munich (80), Erfurt (40) and Los Angeles (160), in the order of the level. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void filterKeepsTheCitiesAboveThirtyFive(Art art) throws Exception {
        String shortQuestion = "Cities with an Amount above 35, names only";
        String longQuestion = """
                List every city whose Amount is greater than 35, in the order of the geography. Show only the names, no
                values.
                """;
        String typedQuestion = "cities above 35";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Filter([Geo].[Geo].[City].Members, [Measures].[Amount] > 35) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Los Angeles");
    }
}
