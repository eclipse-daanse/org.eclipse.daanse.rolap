/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.itests.worlds.query.validation;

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

/**
 * Where a member is wanted, a dimension or a dimension and hierarchy stands for the default member of its hierarchy,
 * also when both are called Geo; a dimension of two hierarchies named without one fails while the statement is
 * translated, on an axis as in a function.
 */
@NoQuestion("checks how a statement is checked before it runs")
class ADimensionStandsForItsDefaultMemberTest {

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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Place", d -> d
                        .hierarchy("Countries", h -> h.allMember("All Countries")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Country", l -> l.column(geo.columnNamed("country"))))
                        .hierarchy("States", h -> h.allMember("All States")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("State", l -> l.column(geo.columnNamed("state")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Place", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The messages of the failure, cause after cause, or "ran" when the statement ran. */
    private static String failure(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            open.execute(mdx);
            return "ran";
        } catch (RuntimeException e) {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                messages.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage()).append('\n');
            }
            return messages.toString();
        }
    }

    /** [Geo] and [Geo].[Geo] where a member is wanted stand for the default member, All Geo, which reads
     * 315. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theDimensionIsItsAllMember(Art art) throws Exception {
        Result dimension = ask(world(), art, "SELECT {[Geo]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.names(dimension, 0)).containsExactly("All Geo");
        assertThat(SmallWorld.number(dimension, 0)).isEqualTo(315.0);
        Result hierarchy = ask(world(), art, "SELECT {[Geo].[Geo]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.names(hierarchy, 0)).containsExactly("All Geo");
    }

    /** A dimension of two hierarchies named without one on an axis fails, saying it holds more than one
     * hierarchy. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void twoHierarchiesOnAnAxisNeedOneNamed(Art art) throws Exception {
        assertThat(failure(world(), art, "SELECT {[Place]} ON 0 FROM [Sales]"))
                .containsIgnoringCase("more than one hierarchy");
    }

    /** The same dimension in a function fails the same way, with "more than one hierarchy". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void twoHierarchiesInAFunctionNeedOneNamed(Art art) throws Exception {
        assertThat(failure(world(), art, "WITH MEMBER [Measures].[N] AS [Place].Children.Count"
                + " SELECT {[Measures].[N]} ON 0 FROM [Sales]")).containsIgnoringCase("more than one hierarchy");
    }
}
