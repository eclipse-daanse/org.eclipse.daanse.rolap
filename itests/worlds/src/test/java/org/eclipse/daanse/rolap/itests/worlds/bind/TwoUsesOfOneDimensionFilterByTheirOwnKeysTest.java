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
package org.eclipse.daanse.rolap.itests.worlds.bind;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * The shared Geo used twice in one cube, as Ship and as Bill, filters each use by its own fact key: a pair of cities
 * shows only the facts whose two keys both match, CrossJoin without NON EMPTY shows the other pairs empty, NON EMPTY
 * and NonEmptyCrossJoin keep exactly the three pairs with facts. Joined by the same key, the two uses keep only the
 * diagonal.
 */
@NoQuestion("checks how a description binds")
class TwoUsesOfOneDimensionFilterByTheirOwnKeysTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Shipped from Jena billed to Erfurt 10, Jena to Jena 20, Munich to Jena 40. */
    static final String SALES = """
            ship_geo,bill_geo,amount
            1,2,10
            1,1,20
            4,1,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t
                        .column("ship_geo", ValueKind.INTEGER)
                        .column("bill_geo", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c
                .dimension("Ship", "Geo").dimension("Bill", "Geo")
                .facts(RelationalSource.Table.of(sales))
                .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                .join("Bill", UsageJoin.by(sales.columnNamed("bill_geo")))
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

    /**
     * Asks each expression as a calculated measure, all in one query, and lists the ones whose value differs from the
     * one expected after it: a number compares by value, null means an empty cell, anything else by equals.
     */
    private static void expect(SmallWorld world, Art art, String where, Object... pairs) throws Exception {
        StringBuilder mdx = new StringBuilder("WITH");
        StringBuilder columns = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            mdx.append(" MEMBER [Measures].[E").append(i / 2).append("] AS ").append(pairs[i]);
            columns.append(i == 0 ? "" : ", ").append("[Measures].[E").append(i / 2).append(']');
        }
        mdx.append(" SELECT {").append(columns).append("} ON 0 FROM [Sales]").append(where);
        Result result = ask(world, art, mdx.toString());
        Map<Object, String> wrong = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            Object value = SmallWorld.value(result, i / 2);
            Object expected = pairs[i + 1];
            boolean same = expected == null ? value == null
                    : expected instanceof Number number && value instanceof Number actual
                            ? Double.compare(number.doubleValue(), actual.doubleValue()) == 0
                            : expected.equals(value);
            if (!same) {
                wrong.put(pairs[i], value + " (" + (value == null ? "" : value.getClass().getSimpleName())
                        + ", expected " + expected + ")");
            }
        }
        assertThat(wrong).isEmpty();
    }

    private static final String JENA = "[Germany].[Thuringia].[Jena]";
    private static final String ERFURT = "[Germany].[Thuringia].[Erfurt]";
    private static final String MUNICH = "[Germany].[Bavaria].[Munich]";
    private static final String PAIRS = "CrossJoin([Ship].[Geo].[City].Members, [Bill].[Geo].[City].Members)";

    private static String pair(String ship, String bill) {
        return "([Ship].[Geo]." + ship + ", [Bill].[Geo]." + bill + ", [Measures].[Amount])";
    }

    /** Both uses joined by the ship column. */
    private static CatalogDef sameKey(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.dimension("Ship", "Geo").dimension("Bill", "Geo")
                        .facts(RelationalSource.Table.of(sales))
                        .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                        .join("Bill", UsageJoin.by(sales.columnNamed("ship_geo")))
                        .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    /**
     * Each use filters by its own key: Jena shipped and billed to Erfurt is 10, Jena/Jena 20, Munich/Jena 40 and
     * Munich/Erfurt empty; the cross join has 36 pairs, NonEmptyCrossJoin 3.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachUseFiltersByItsOwnKey(Art art) throws Exception {
        expect(world(), art, "", pair(JENA, ERFURT), 10, pair(JENA, JENA), 20, pair(MUNICH, JENA), 40,
                pair(MUNICH, ERFURT), null, "Count(" + PAIRS + ")", 36,
                "Count(NonEmptyCrossJoin([Ship].[Geo].[City].Members, [Bill].[Geo].[City].Members))", 3);
    }

    /**
     * NON EMPTY over the pairs of Ship and Bill cities keeps exactly the three with facts: Munich/Jena, Jena/Erfurt
     * and Jena/Jena.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nonEmptyKeepsThePairsWithFacts(Art art) throws Exception {
        Result result = ask(world(), art,
                "SELECT {[Measures].[Amount]} ON 0, NON EMPTY " + PAIRS + " ON 1 FROM [Sales]");
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Munich", "Jena"), List.of("Jena", "Erfurt"),
                List.of("Jena", "Jena"));
    }

    /** Without NON EMPTY the cross join of the two uses lists all 36 city pairs, only 3 of them with a value. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutNonEmptyTheOtherPairsAreEmpty(Art art) throws Exception {
        Result result = ask(world(), art, "SELECT {[Measures].[Amount]} ON 0, " + PAIRS + " ON 1 FROM [Sales]");
        int filled = 0;
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            filled += SmallWorld.value(result, 0, row) == null ? 0 : 1;
        }
        assertThat(result.getAxes()[1].getPositions()).hasSize(36);
        assertThat(filled).isEqualTo(3);
    }

    /**
     * With both uses joined by the ship column, NON EMPTY keeps only the diagonal pairs Munich/Munich and
     * Jena/Jena, and Jena/Jena shows 30, all Jena shipments.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void bothUsesOnOneKeyKeepOnlyTheDiagonal(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, sameKey(world))) {
            Result result = open.execute(
                    "SELECT {[Measures].[Amount]} ON 0, NON EMPTY " + PAIRS + " ON 1 FROM [Sales]");
            assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Munich", "Munich"),
                    List.of("Jena", "Jena"));
            assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(30.0);
        }
    }
}
