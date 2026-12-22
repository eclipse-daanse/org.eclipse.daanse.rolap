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
package org.eclipse.daanse.rolap.itests.worlds.query.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.Assertions;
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

/**
 * Switches of the configuration act in the query when set and not when off: names in another case find Jena only
 * without caseSensitive; an invalid member in a set is dropped only with ignoreInvalidMembersDuringQuery; a NULL
 * denominator gives NULL only with nullDenominatorProducesNull.
 */
@NoQuestion("checks settings of a statement")
class SwitchesOnAndOffTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result askWith(Art art, String key, Object value, String mdx) throws Exception {
        SmallWorld world = world().config(key, value);
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Names in lower case find Jena (30) when caseSensitive is off and fail with "MDX object ... not
     * found" when it is on. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void caseSensitive(Art art) throws Exception {
        String lower = "SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE [geo].[geo].[germany].[thuringia].[jena]";
        assertThat(SmallWorld.number(askWith(art, "caseSensitive", false, lower), 0)).isEqualTo(30.0);
        Assertions.assertThatThrownBy(() -> askWith(art, "caseSensitive", true, lower))
                .hasStackTraceContaining(
                        "MDX object '[geo].[geo].[germany].[thuringia].[jena]' not found in cube 'Sales'");
    }

    /** An invalid member in a set is dropped, leaving Jena, with ignoreInvalidMembersDuringQuery on, and
     * fails the query naming Atlantis with it off. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void ignoreInvalidMembers(Art art) throws Exception {
        String atlantis = "SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Atlantis]} ON 1 FROM [Sales]";
        assertThat(SmallWorld.names(askWith(art, "ignoreInvalidMembersDuringQuery", true, atlantis), 1))
                .containsExactly("Jena");
        Assertions.assertThatThrownBy(
                () -> askWith(art, "ignoreInvalidMembersDuringQuery", false, atlantis))
                .hasStackTraceContaining("MDX object '[Geo].[Geo].[Germany].[Atlantis]' not found in cube 'Sales'");
    }

    /** A NULL denominator gives an empty cell with nullDenominatorProducesNull on and a value with it off. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nullDenominator(Art art) throws Exception {
        String ratio = "WITH MEMBER [Measures].[Ratio] AS [Measures].[Amount] / NULL"
                + " SELECT {[Measures].[Ratio]} ON 0 FROM [Sales] WHERE [Geo].[Geo].[Germany].[Thuringia].[Jena]";
        assertThat(SmallWorld.number(askWith(art, "nullDenominatorProducesNull", true, ratio), 0)).isNull();
        assertThat(SmallWorld.number(askWith(art, "nullDenominatorProducesNull", false, ratio), 0)).isNotNull();
    }
}
