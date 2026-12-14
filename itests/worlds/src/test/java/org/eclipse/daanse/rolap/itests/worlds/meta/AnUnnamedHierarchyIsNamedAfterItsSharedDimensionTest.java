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
package org.eclipse.daanse.rolap.itests.worlds.meta;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.element.Member;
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
 * A hierarchy without a name of its own is named after its shared dimension in every use, as Analysis Services names
 * the hierarchies of a renamed use after the database dimension.
 */
class AnUnnamedHierarchyIsNamedAfterItsSharedDimensionTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Bavaria,Munich
            """;

    static final String SALES = """
            ship_geo,bill_geo,amount
            1,2,10
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("ship_geo", ValueKind.INTEGER).column("bill_geo", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop that shipped from Jena and billed to Munich.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Ship]"),
                                Target.in("Sales", ElementType.DIMENSION, "[Bill]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .dimension("Geo", d -> d.description("Country, state and city; its hierarchy has no name of its own.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.description("What the shop sold, by where it was shipped from and billed to.")
                        .dimension("Ship", "Geo", u -> u.description("Where a sale was shipped from."))
                        .dimension("Bill", "Geo", u -> u.description("Where a sale was billed to."))
                        .facts(RelationalSource.Table.of(sales))
                        .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                        .join("Bill", UsageJoin.by(sales.columnNamed("bill_geo")))
                        .measure("Amount", m -> m.description("The amount of a sale.")
                                .column(sales.columnNamed("amount"))))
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
    void bothUsesNameTheHierarchyGeo(Art art) throws Exception {
        String shortQuestion = "Amount shipped to Jena and billed to Munich";
        String longQuestion = """
                Show the Amount of the sales shipped to Jena and billed to Munich.
                """;
        String typedQuestion = "amount ship jena bill munich";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       {([Ship].[Geo].[Germany].[Thuringia].[Jena], [Bill].[Geo].[Germany].[Bavaria].[Munich])} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        List<Member> tuple = result.getAxes()[1].getPositions().get(0);
        assertThat(tuple).extracting(m -> m.getHierarchy().getName()).containsExactly("Geo", "Geo");
        assertThat(tuple).extracting(Member::getUniqueName).containsExactly(
                "[Ship].[Geo].[Germany].[Thuringia].[Jena]", "[Bill].[Geo].[Germany].[Bavaria].[Munich]");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(10.0);
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void aUseOfTheDimensionAloneIsItsHierarchy(Art art) throws Exception {
        String shortQuestion = "Amount billed to Germany";
        String longQuestion = """
                Show the Amount of all sales billed to an address in Germany.
                """;
        String typedQuestion = "billed germany amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Bill].[Germany]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(10.0);
    }
}
