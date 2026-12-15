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
package org.eclipse.daanse.rolap.itests.worlds.fun.aggregate;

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
 * A cube Sales with a Geo dimension (Country, State, City) and the measure Amount: five of the six cities sold
 * (Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160), Paris has no sale. Count of the city members is 6,
 * with or without INCLUDEEMPTY, because a set of members holds every member. Count of the cities crossed with
 * {Amount} and EXCLUDEEMPTY is 5, Paris left out; the keyword is read in any letter case. The measure is named in
 * the crossed set because inside a calculated measure the current measure is that measure itself, which would have
 * no cells to test.
 */
class CountWithAndWithoutEmptyTest {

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

    /** Count of the cities is 6, also with INCLUDEEMPTY; with EXCLUDEEMPTY, in either case of the keyword, it is
     * 5, as Paris sold nothing. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void sixAndFive(Art art) throws Exception {
        String shortQuestion = "Number of cities, with and without the empty ones";
        String longQuestion = """
                Show four calculated values: All, the number of all cities; Inc, the number of all cities, empty ones
                included; Exc, the number of all cities with an Amount; and Lower, again the number of all cities with
                an Amount.
                """;
        String typedQuestion = "how many cities, counting empty or not";
        // the count of non-empty cells names its measure: in a calculated measure the current one is
        // the measure itself
        String mdx = """
                WITH
                    MEMBER [Measures].[All] AS
                        Count([Geo].[Geo].[City].Members)
                    MEMBER [Measures].[Inc] AS
                        Count([Geo].[Geo].[City].Members, INCLUDEEMPTY)
                    MEMBER [Measures].[Exc] AS
                        Count([Geo].[Geo].[City].Members * {[Measures].[Amount]}, EXCLUDEEMPTY)
                    MEMBER [Measures].[Lower] AS
                        Count([Geo].[Geo].[City].Members * {[Measures].[Amount]}, excludeempty)
                SELECT {[Measures].[All], [Measures].[Inc], [Measures].[Exc], [Measures].[Lower]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(6.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(6.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(5.0);
        assertThat(SmallWorld.number(result, 3)).isEqualTo(5.0);
    }
}
