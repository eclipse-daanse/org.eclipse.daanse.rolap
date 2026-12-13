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
package org.eclipse.daanse.rolap.itests.worlds.bind;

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
 * A level keyed by a text column, typed in the description and by no database, reads the children of a member by its
 * text key: the states of Germany are Bavaria and Thuringia, and a city coded G200 is found by its code.
 *
 * <p>G100 sold 10, G200 40, M100 80.
 */
class ATextKeyIsComparedAsTextTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,G100
            2,Germany,Thuringia,G200
            3,Germany,Bavaria,M100
            """;

    static final String SALES = """
            geo_id,amount
            1,10
            2,40
            3,80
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
                .description("A shop whose cities are coded by text: G100 and G200 in Thuringia, M100 in Bavaria.")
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

    /** The states of Germany, read by the text keys of their cities: Bavaria 80, Thuringia 10 + 40 = 50. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theStatesOfGermany(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of each state of Germany";
            String longQuestion = """
                    Show the Amount of every state of Germany, the states in the rows.
                    """;
            String typedQuestion = "germany states amount";
            String mdx = """
                    SELECT {[Measures].[Amount]} ON COLUMNS,
                           [Geo].[Geo].[Germany].Children ON ROWS
                    FROM [Sales]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.names(result, 1)).containsExactly("Bavaria", "Thuringia");
            assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(80.0);
            assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(50.0);
        }
    }

    /** The city coded G200 is found by its code: 40. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityByItsCode(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of the city G200";
            String longQuestion = """
                    Show the Amount of the city with the code G200 in Thuringia, Germany.
                    """;
            String typedQuestion = "amount city g200";
            String mdx = """
                    SELECT {[Measures].[Amount]} ON COLUMNS
                    FROM [Sales]
                    WHERE [Geo].[Geo].[Germany].[Thuringia].[G200]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(40.0);
        }
    }
}
