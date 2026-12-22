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
 * NON EMPTY over a set of several levels drops every empty member, whatever its level: France, its state and Paris;
 * over TopCount it drops the empty ones after TopCount picked.
 */
class NonEmptyOverEveryLevelTest {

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

    /** NON EMPTY over all members of the geography drops every empty one of any level, France, its state
     * and Paris, and keeps the other eleven members in the order of the geography. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void franceAndItsStateAndParisDrop(Art art) throws Exception {
        String shortQuestion = "Amount of every place of the geography that has an Amount";
        String longQuestion = """
                Show the Amount of the total and every country, state and city of the geography that has an Amount, in
                the order of the geography.
                """;
        String typedQuestion = "amount for every geo place that has sales";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       NON EMPTY [Geo].[Geo].Members ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("All Geo", "Germany", "Bavaria", "Munich",
                "Thuringia", "Erfurt", "Jena", "Weimar", "USA", "California", "Los Angeles");
    }

    /** TopCount of six cities picks them first, the empty Paris being the sixth and dropped after, so five
     * stay: Los Angeles, Munich, Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void topCountPicksThenNonEmptyDrops(Art art) throws Exception {
        String shortQuestion = "The six best cities by Amount, those with an Amount";
        String longQuestion = """
                Of the 6 cities with the highest Amount, the highest first, show the Amount of each that has an Amount.
                """;
        String typedQuestion = "top 6 cities by amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       NON EMPTY TopCount([Geo].[Geo].[City].Members, 6, [Measures].[Amount]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich", "Erfurt", "Jena", "Weimar");
    }
}
