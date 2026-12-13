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
package org.eclipse.daanse.rolap.itests.worlds.query;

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
 * A member is named under its level, {@code [Geo].[City].[Jena]}. A name two cities share names the first of them in
 * level order: Neustadt in Bavaria comes before Neustadt in Thuringia.
 *
 * <p>Jena sold twice (10 + 20), Munich 80, Neustadt in Bavaria 5, Neustadt in Thuringia 7.
 */
class AMemberIsNamedUnderItsLevelTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Neustadt
            3,Germany,Bavaria,Munich
            4,Germany,Bavaria,Neustadt
            """;

    static final String SALES = """
            geo_id,amount
            1,10
            1,20
            2,7
            3,80
            4,5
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
                .description("A shop in Jena, Munich and two towns named Neustadt, in Bavaria and in Thuringia.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made.").hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    /** Jena named under its level is the city of Thuringia: 10 + 20 = 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityUnderItsLevel(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of Jena and its full name";
            String longQuestion = """
                    Show the Amount of the city Jena and the full name of Jena as the cube knows it.
                    """;
            String typedQuestion = "jena amount + unique name";
            String mdx = """
                    WITH MEMBER [Measures].[Name] AS '[Geo].[City].[Jena].UniqueName'
                    SELECT {[Measures].[Amount], [Measures].[Name]} ON COLUMNS
                    FROM [Sales]
                    WHERE [Geo].[City].[Jena]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(30.0);
            assertThat(SmallWorld.value(result, 1)).isEqualTo("[Geo].[Geo].[Germany].[Thuringia].[Jena]");
        }
    }

    /** Bavaria named under its hierarchy and level: Munich 80 and Neustadt 5 = 85. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aStateUnderItsHierarchyAndLevel(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of Bavaria";
            String longQuestion = """
                    Show the Amount of the state Bavaria and its full name.
                    """;
            String typedQuestion = "bavaria amount";
            String mdx = """
                    WITH MEMBER [Measures].[Name] AS '[Geo].[Geo].[State].[Bavaria].UniqueName'
                    SELECT {[Measures].[Amount], [Measures].[Name]} ON COLUMNS
                    FROM [Sales]
                    WHERE [Geo].[Geo].[State].[Bavaria]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(85.0);
        }
    }

    /** Neustadt, a name two cities share, names the first in level order: the one in Bavaria, 5. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aSharedNameUnderItsLevelIsTheFirstInLevelOrder(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of Neustadt";
            String longQuestion = """
                    Show the Amount of the city Neustadt and the full name of the Neustadt meant.
                    """;
            String typedQuestion = "neustadt amount";
            String mdx = """
                    WITH MEMBER [Measures].[Name] AS '[Geo].[City].[Neustadt].UniqueName'
                    SELECT {[Measures].[Amount], [Measures].[Name]} ON COLUMNS
                    FROM [Sales]
                    WHERE [Geo].[City].[Neustadt]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(5.0);
            assertThat(SmallWorld.value(result, 1)).isEqualTo("[Geo].[Geo].[Germany].[Bavaria].[Neustadt]");
        }
    }
}
