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
package org.eclipse.daanse.rolap.itests.worlds.query.names;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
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
 * StrToSet and StrToTuple read a text: an empty list is the empty set; a member of another hierarchy than the one
 * named fails with a message, as a tuple of the wrong number of members does; the member form of StrToTuple names an
 * unknown member and the cube; with unknown members ignored, a tuple that cannot be read is a null tuple, no error.
 */
@NoQuestion("checks how a name is resolved")
class AStringReadAsASetOrATupleTest {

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
                .dimension("Geo", d -> d
                        .hierarchy("Geo", h -> h.allMember("All Geo")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("Country", l -> l.column(geo.columnNamed("country")))
                                .level("State", l -> l.column(geo.columnNamed("state")))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("States", h -> h.allMember("All States")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("State", l -> l.column(geo.columnNamed("state")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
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

    /** StrToSet of "{}" is the empty set, with the count 0. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anEmptyListIsTheEmptySet(Art art) throws Exception {
        Result result = ask(world(), art, "WITH MEMBER [Measures].[N] AS Count(StrToSet(\"{}\", [Geo].[Geo]))"
                + " SELECT {[Measures].[N]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(0.0);
    }

    /** StrToSet naming a member of another hierarchy than the one given fails the query. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMemberOfAnotherHierarchyFails(Art art) throws Exception {
        assertThat(failure(world(), art, "SELECT StrToSet(\"{[Geo].[States].[Thuringia]}\", [Geo].[Geo]) ON 0"
                + " FROM [Sales]")).isNotEqualTo("ran");
    }

    /** StrToTuple of a tuple with the wrong number of members fails the query. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aTupleOfTheWrongSizeFails(Art art) throws Exception {
        assertThat(failure(world(), art, "SELECT {StrToTuple(\"([Geo].[Geo].[Germany])\", [Geo].[Geo], [Geo].[States])}"
                + " ON 0 FROM [Sales]")).isNotEqualTo("ran");
    }

    /** The member form of StrToTuple fails for the unknown Saxony and names it and the cube Sales. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theMemberFormNamesTheUnknownMember(Art art) throws Exception {
        assertThat(failure(world(), art, "SELECT {StrToTuple(\"[Geo].[Geo].[Germany].[Saxony]\", [Geo].[Geo])}"
                + " ON 0 FROM [Sales]")).contains("Saxony").contains("Sales");
    }

    /** With unknown members ignored, a tuple that cannot be read is a null tuple and its cell is empty, no
     * error. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anUnreadableTupleIgnoredIsANullTuple(Art art) throws Exception {
        SmallWorld ignoring = world().config(ConfigConstants.IGNORE_INVALID_MEMBERS_DURING_QUERY, true);
        Result result = ask(ignoring, art, "WITH MEMBER [Measures].[V] AS"
                + " (StrToTuple(\"([Geo].[Geo].[Germany].[Saxony], [Geo].[States].[Thuringia])\", [Geo].[Geo],"
                + " [Geo].[States]), [Measures].[Amount]) SELECT {[Measures].[V]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isNull();
    }
}
