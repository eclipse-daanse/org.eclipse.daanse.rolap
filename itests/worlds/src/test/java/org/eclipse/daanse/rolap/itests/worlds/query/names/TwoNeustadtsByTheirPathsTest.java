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
package org.eclipse.daanse.rolap.itests.worlds.query.names;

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
 * Two cities of one name under different states are found each by its full path and read only their own sales:
 * Neustadt in Thuringia 5, Neustadt in Bavaria 7; both stand as rows of their own, and their states add them up.
 */
class TwoNeustadtsByTheirPathsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Neustadt
            3,Germany,Bavaria,Neustadt
            4,Germany,Bavaria,Munich
            """;

    /** Jena 30, Neustadt in Thuringia 5, Neustadt in Bavaria 7, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,5
            3,7
            4,80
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
                .description("A shop in two towns named Neustadt, one in Thuringia and one in Bavaria.")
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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Two cities named Neustadt are found each by its full path and read only their own sales: 5 in
     * Thuringia and 7 in Bavaria. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachByItsPath(Art art) throws Exception {
        String shortQuestion = "Amount of Neustadt in Thuringia and of Neustadt in Bavaria";
        String longQuestion = """
                Show the Amount of Neustadt in Thuringia and of Neustadt in Bavaria.
                """;
        String typedQuestion = "neustadt thuringia vs neustadt bavaria amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Neustadt],
                        [Geo].[Geo].[Germany].[Bavaria].[Neustadt]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Neustadt", "Neustadt");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(5.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(7.0);
    }

    /** The cities in the order of the geography are Munich, Neustadt, Jena, Neustadt: both Neustadts stand
     * as rows of their own. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyCity(Art art) throws Exception {
        String shortQuestion = "Every city, names only";
        String longQuestion = """
                List every city, in the order of the geography. Show only the names, no values.
                """;
        String typedQuestion = "all cities";
        String mdx = """
                SELECT {} ON COLUMNS,
                       [Geo].[Geo].[City].Members ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Neustadt", "Jena", "Neustadt");
    }

    /** Bavaria adds the Neustadt of Bavaria to its other sales and reads 87. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void bavaria(Art art) throws Exception {
        String shortQuestion = "Amount of Bavaria";
        String longQuestion = """
                For Bavaria, show the Amount.
                """;
        String typedQuestion = "bavaria sales amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Bavaria]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(87.0);
    }
}
