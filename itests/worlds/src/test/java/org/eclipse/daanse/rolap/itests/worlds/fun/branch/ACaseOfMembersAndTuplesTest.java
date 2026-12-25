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
package org.eclipse.daanse.rolap.itests.worlds.fun.branch;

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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * CASE with a member or tuple as a branch gives its cell where a value is wanted (Munich's own 80, Jena Germany's
 * 155), the member itself on an axis (Germany), and an empty cell without ELSE where nothing matches.
 */
class ACaseOfMembersAndTuplesTest {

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

    /** A CASE with a tuple as a branch gives its cell where a value is wanted: Munich (80 > 50) keeps its own 80,
     * Jena (30) takes Germany's 155. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aValueWanted(Art art) throws Exception {
        String shortQuestion = "The Amount of Munich and Jena, or Germany's where a city sold 50 or less";
        String longQuestion = """
                For Munich and Jena show a calculated value named C: the Amount where the Amount is greater than 50,
                else the Amount of Germany.
                """;
        String typedQuestion = "munich, jena amount; germany if city <= 50";
        String mdx = """
                WITH
                    MEMBER [Measures].[C] AS
                        CASE WHEN [Measures].[Amount] > 50 THEN [Measures].[Amount]
                             ELSE ([Measures].[Amount], [Geo].[Geo].[Germany]) END
                SELECT {[Measures].[C]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Bavaria].[Munich], [Geo].[Geo].[Germany].[Thuringia].[Jena]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(column(result)).containsExactly(80.0, 155.0);
    }

    /** A CASE whose branch is a member gives that member on an axis: the taken branch gives Germany, not its
     * first child. */
    @NoQuestion("a constant condition: checks a place chosen by CASE on an axis")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMemberOnAnAxis(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, {CASE WHEN 1 = 1 THEN"
                + " [Geo].[Geo].[Germany] ELSE [Geo].[Geo].[Germany].FirstChild END} ON 1 FROM [Sales]"), 1))
                .containsExactly("Germany");
    }

    /** A CASE without ELSE where no condition holds is an empty cell, for a measure branch and for a tuple branch
     * alike. */
    @NoQuestion("a condition that never holds: checks CASE without ELSE")
    @ParameterizedTest
    @EnumSource(Art.class)
    void noMatchWithoutElse(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[V] AS CASE WHEN 1 = 0 THEN [Measures].[Amount] END"
                + " MEMBER [Measures].[M] AS CASE WHEN 1 = 0 THEN ([Measures].[Amount], [Geo].[Geo].[Germany]) END"
                + " SELECT {[Measures].[V], [Measures].[M]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.value(result, 0)).isNull();
        assertThat(SmallWorld.value(result, 1)).isNull();
    }

    /** The numbers of the first column down the rows. */
    private static List<Double> column(Result result) {
        List<Double> values = new ArrayList<>();
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            values.add(SmallWorld.number(result, 0, row));
        }
        return values;
    }
}
