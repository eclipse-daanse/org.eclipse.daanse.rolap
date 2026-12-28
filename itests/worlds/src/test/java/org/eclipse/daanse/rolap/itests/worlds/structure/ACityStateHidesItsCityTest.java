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
package org.eclipse.daanse.rolap.itests.worlds.structure;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.HideMember;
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
 * In a ragged hierarchy a city named like its state is hidden: Berlin is a state and a city of one name, so the
 * state stands without a child, and every visible ancestor still sums the facts below it -- Germany 120.
 */
class ACityStateHidesItsCityTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Berlin,Berlin
            """;

    /** Jena 30, Erfurt 40, Berlin 50. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,50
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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo").ragged()
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .hideMemberIf(HideMember.IF_PARENTS_NAME))))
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

    /** In the ragged hierarchy Berlin, a state and a city of one name, shows its 50 but has no child, while
     * Thuringia's children are listed beside it.
     */
    @NoQuestion("checks the structure a catalog binds to")
    @ParameterizedTest
    @EnumSource(Art.class)
    void berlinStandsWithoutAChild(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Germany].Children,"
                + " [Geo].[Geo].[Germany].[Berlin].Children} ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Berlin", "Thuringia");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(50.0);
    }

    /** Germany sums the facts below the hidden city too: 30 + 40 + 50 = 120. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanySumsEveryCity(Art art) throws Exception {
        String shortQuestion = "Amount of Germany";
        String longQuestion = """
                For Germany, show the Amount.
                """;
        String typedQuestion = "germany amount";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(120.0);
    }

    /** TopCount over the cities ranks the visible ones only: Erfurt 40, Jena 30 -- the hidden Berlin takes no place. */
    @NoQuestion("checks the structure a catalog binds to")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTopCountRanksTheVisibleCities(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, TopCount([Geo].[Geo].[City].Members, 3,"
                + " [Measures].[Amount]) ON 1 FROM [Sales]"), 1)).containsExactly("Erfurt", "Jena");
    }
}
