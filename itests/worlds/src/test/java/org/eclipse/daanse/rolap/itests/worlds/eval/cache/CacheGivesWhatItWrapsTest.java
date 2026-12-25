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
package org.eclipse.daanse.rolap.itests.worlds.eval.cache;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.assertj.core.api.Assertions;

/**
 * An expression wrapped in Cache gives what it gives without: a number, a text, a member and a set, also as the set
 * and the key of Order; Cache without an argument or with two fails the choice of the function.
 */
@NoQuestion("checks the caches of the evaluation")
class CacheGivesWhatItWrapsTest {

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

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Cache gives what the wrapped expression gives: under Jena a number (2 x 30 = 60), a text "Jena", a
     * member (the parent "Thuringia") and a set (six cities). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyKind(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Number] AS Cache([Measures].[Amount] * 2)"
                + " MEMBER [Measures].[Text] AS Cache([Geo].[Geo].CurrentMember.Name)"
                + " MEMBER [Measures].[Member] AS Cache([Geo].[Geo].CurrentMember.Parent).Name"
                + " MEMBER [Measures].[Set] AS Count(Cache([Geo].[Geo].[City].Members))"
                + " SELECT {[Measures].[Number], [Measures].[Text], [Measures].[Member], [Measures].[Set]} ON 0"
                + " FROM [Sales] WHERE [Geo].[Geo].[Germany].[Thuringia].[Jena]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(60.0);
        assertThat(SmallWorld.value(result, 1)).isEqualTo("Jena");
        assertThat(SmallWorld.value(result, 2)).isEqualTo("Thuringia");
        assertThat(SmallWorld.number(result, 3)).isEqualTo(6.0);
    }

    /** Cache as the set and as the key of Order gives the cities by descending amount: Los Angeles, Munich,
     * Erfurt, Jena, Weimar, Paris. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void inOrder(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, Order(Cache([Geo].[Geo].[City].Members),"
                + " Cache([Measures].[Amount]), BDESC) ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Los Angeles", "Munich", "Erfurt", "Jena", "Weimar",
                "Paris");
    }

    /** Cache() and Cache(1, 2) match no function: "No function matches signature 'Cache(". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void noArgumentOrTwo(Art art) throws Exception {
        for (String cache : new String[] { "Cache()", "Cache(1, 2)" }) {
            Assertions.assertThatThrownBy(() -> ask(art, "WITH MEMBER [Measures].[X] AS " + cache
                    + " SELECT {[Measures].[X]} ON 0 FROM [Sales]"))
                    .hasStackTraceContaining("No function matches signature 'Cache(");
        }
    }
}
