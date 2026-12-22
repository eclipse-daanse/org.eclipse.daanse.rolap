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
package org.eclipse.daanse.rolap.itests.worlds.eval.namedsets;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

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
 * Iterating a named set or an alias, Current is the element and CurrentOrdinal its place from 0: the first two
 * of Jena, Erfurt, Weimar are Jena and Erfurt, by ordinal downwards they run Weimar, Erfurt, Jena, and the alias t
 * finds Erfurt at 1. Over a set of tuples Current is the whole tuple.
 */
@NoQuestion("checks the current element and its place while a list is gone through")
class CurrentAndCurrentOrdinalOfANamedSetTest {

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

    /** CurrentOrdinal counts from 0: of Jena, Erfurt and Weimar the ordinals below 2 are Jena and Erfurt,
     * ordered downwards Weimar, Erfurt, Jena; the alias t finds Erfurt at 1, and Current is the element,
     * Jena and Erfurt. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void ordinalsAndAlias(Art art) throws Exception {
        String with = "WITH SET [S] AS {[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Thuringia].[Weimar]}";
        assertThat(SmallWorld.names(ask(art, with + " SELECT {} ON 0, Filter([S], [S].CurrentOrdinal < 2) ON 1"
                + " FROM [Sales]"), 1)).containsExactly("Jena", "Erfurt");
        assertThat(SmallWorld.names(ask(art, with + " SELECT {} ON 0, Order([S], [S].CurrentOrdinal, BDESC) ON 1"
                + " FROM [Sales]"), 1)).containsExactly("Weimar", "Erfurt", "Jena");
        assertThat(SmallWorld.names(ask(art, "SELECT {} ON 0,"
                + " Filter({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Thuringia].[Weimar]} AS"
                + " t, t.CurrentOrdinal = 1) ON 1"
                + " FROM [Sales]"), 1)).containsExactly("Erfurt");
        assertThat(SmallWorld.names(ask(art, "SELECT {} ON 0,"
                + " Generate({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} AS t, {t.Current}) ON 1"
                + " FROM [Sales]"), 1)).containsExactly("Jena", "Erfurt");
    }

    /** A set of tuples: Current is the whole tuple, a city with its measure. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCurrentTupleOfASetOfTuples(Art art) throws Exception {
        String with = "WITH SET [T] AS {([Geo].[Geo].[Germany].[Thuringia].[Jena], [Measures].[Amount]),"
                + " ([Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Measures].[Amount])}";
        assertThat(SmallWorld.tuples(ask(art, with + " SELECT {} ON 0, Generate([T], {[T].Current}) ON 1"
                + " FROM [Sales]"), 1)).containsExactly(List.of("Jena", "Amount"), List.of("Erfurt", "Amount"));
        assertThat(SmallWorld.tuples(ask(art, with + " SELECT {} ON 0, Filter([T], [T].CurrentOrdinal = 1) ON 1"
                + " FROM [Sales]"), 1)).containsExactly(List.of("Erfurt", "Amount"));
    }
}
