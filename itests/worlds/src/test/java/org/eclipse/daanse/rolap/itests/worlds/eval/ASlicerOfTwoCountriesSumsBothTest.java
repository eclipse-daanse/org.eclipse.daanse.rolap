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

/** A slicer that is a set of members of one hierarchy sums the facts of its members. */
class ASlicerOfTwoCountriesSumsBothTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            4,France,Ile-de-France,Paris
            5,USA,California,Los Angeles
            """;

    static final String SALES = """
            geo_id,amount
            1,10
            1,20
            2,40
            3,80
            5,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop that sold in Germany and the USA and nothing in France.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    /** On the rows the countries are France (empty, no facts), Germany 150 and the USA 160. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachCountrySumsItsCities(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of every country";
            String longQuestion = """
                    Show the Amount of every country, in the order of the geography.
                    """;
            String typedQuestion = "amount by country";
            String mdx = """
                    SELECT {[Measures].[Amount]} ON COLUMNS,
                           [Geo].[Geo].[Country].Members ON ROWS
                    FROM [Sales]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.names(result, 1)).containsExactly("France", "Germany", "USA");
            assertThat(SmallWorld.number(result, 0, 0)).as("France has no facts").isNull();
            assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(150.0);
            assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(160.0);
        }
    }

    /** A slicer of Germany and the USA sums both: 150 + 160 = 310. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanyAndTheUsa(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of Germany and the USA together";
            String longQuestion = """
                    For Germany and the USA together, show the Amount.
                    """;
            String typedQuestion = "germany + usa amount total";
            String mdx = """
                    SELECT {[Measures].[Amount]} ON COLUMNS
                    FROM [Sales]
                    WHERE {[Geo].[Geo].[Germany], [Geo].[Geo].[USA]}
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(310.0);
        }
    }

    /** A slicer of Germany and France gives Germany's 150, since France has no facts. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanyAndFrance(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of Germany and France together";
            String longQuestion = """
                    For Germany and France together, show the Amount.
                    """;
            String typedQuestion = "amount germany and france summed";
            String mdx = """
                    SELECT {[Measures].[Amount]} ON COLUMNS
                    FROM [Sales]
                    WHERE {[Geo].[Geo].[Germany], [Geo].[Geo].[France]}
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(150.0);
        }
    }
}
