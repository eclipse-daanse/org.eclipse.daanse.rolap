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
package org.eclipse.daanse.rolap.itests.worlds.fun.navigation;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Members of a hierarchy gives every stored member, depth first in the order of the keys; CurrentMember and
 * DefaultMember without context are the All member.
 */
class TheMembersOfAHierarchyInItsOrderTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Members of the hierarchy lists all fourteen members depth first, from All Geo through France, Germany
     * (Bavaria before Thuringia) to USA, ending with Los Angeles. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyMemberDepthFirst(Art art) throws Exception {
        String shortQuestion = "Every place of the geography, names only";
        String longQuestion = """
                List the total and every country, state and city of the geography, in the order of the geography. Show
                only the names, no values.
                """;
        String typedQuestion = "everything in geo, in order";
        String mdx = """
                SELECT {} ON COLUMNS,
                       [Geo].[Geo].Members ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("All Geo", "France", "Ile-de-France", "Paris",
                "Germany", "Bavaria", "Munich", "Thuringia", "Erfurt", "Jena", "Weimar", "USA", "California",
                "Los Angeles");
    }

    /** Without a context the CurrentMember and the DefaultMember of the hierarchy are both All Geo. */
    @NoQuestion("checks the current and the default place without a choice")
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutContextTheAllMember(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Current] AS [Geo].[Geo].CurrentMember.Name"
                + " MEMBER [Measures].[Default] AS [Geo].[Geo].DefaultMember.Name"
                + " SELECT {[Measures].[Current], [Measures].[Default]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.value(result, 0)).isEqualTo("All Geo");
        assertThat(SmallWorld.value(result, 1)).isEqualTo("All Geo");
    }
}
