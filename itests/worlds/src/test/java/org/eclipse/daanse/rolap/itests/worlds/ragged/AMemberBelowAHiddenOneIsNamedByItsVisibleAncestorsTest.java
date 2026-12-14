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
package org.eclipse.daanse.rolap.itests.worlds.ragged;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.HideMember;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A member below a hidden one is named by its visible ancestors and found by that name, in both arts. */
class AMemberBelowAHiddenOneIsNamedByItsVisibleAncestorsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Israel,Israel,Haifa
            3,Israel,Israel,Tel Aviv
            """;

    static final String SALES = """
            geo_id,amount
            1,10
            2,20
            3,40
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
                .description("A shop that sold in Jena, Haifa and Tel Aviv; Israel has no states.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo",
                                Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made; a state named like its country is"
                        + " hidden.").hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")).hideMemberIf(HideMember.IF_PARENTS_NAME))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask question) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(question);
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theCitiesOfIsraelStandBelowTheCountry(Art art) throws Exception {
        String shortQuestion = "Amount of each place in Israel";
        String longQuestion = """
                Show the Amount of every place directly under Israel, the places in the rows.
                """;
        String typedQuestion = "israel places amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Geo].[Geo].[Israel].Children ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Haifa", "Tel Aviv");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(20.0);
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityIsNamedByItsVisibleAncestors(Art art) throws Exception {
        String shortQuestion = "Full name of the second city";
        String longQuestion = """
                Show the full name the cube gives the second city in the list of all cities.
                """;
        String typedQuestion = "unique name 2nd city";
        String mdx = """
                WITH MEMBER [Measures].[Name] AS '[Geo].[Geo].[City].Members.Item(1).UniqueName'
                SELECT {[Measures].[Name]} ON COLUMNS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.value(result, 0)).isEqualTo("[Geo].[Geo].[Israel].[Haifa]");
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityIsFoundByThatName(Art art) throws Exception {
        String shortQuestion = "Amount of Tel Aviv";
        String longQuestion = """
                Show the Amount of the city Tel Aviv in Israel.
                """;
        String typedQuestion = "tel aviv amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Israel].[Tel Aviv]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(40.0);
    }
}
