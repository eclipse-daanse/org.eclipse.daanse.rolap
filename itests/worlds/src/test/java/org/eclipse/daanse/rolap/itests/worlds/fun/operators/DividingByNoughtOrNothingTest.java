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
package org.eclipse.daanse.rolap.itests.worlds.fun.operators;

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
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Division: 6 / 3 is 2, 1 / 0 is plus and -3 / 0 minus infinity, 0 / 0 not a number, an empty numerator empty, empty
 * by empty empty, and an empty denominator beside a number counts as 0, so -2 by Paris' empty cell is minus infinity.
 * With nullDenominatorProducesNull the empty denominator gives an empty cell, while 0 stays infinity.
 */
@NoQuestion("checks the operators at their edges, as Analysis Services answers")
class DividingByNoughtOrNothingTest {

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

    private static final String EMPTY = "([Geo].[Geo].[France].[Ile-de-France].[Paris], [Measures].[Amount])";

    /** 6 / 3 is 2, 1 / 0 plus infinity, -3 / 0 minus infinity, 0 / 0 NaN, an empty numerator or empty by empty is
     * empty, and -2 by Paris' empty cell is minus infinity. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withoutTheSwitch(Art art) throws Exception {
        expect(world(), art, "", "6 / 3", 2, "1 / 0", Double.POSITIVE_INFINITY, "-3 / 0", Double.NEGATIVE_INFINITY,
                "0 / 0", Double.NaN, "NULL / 2", null, "-2 / " + EMPTY, Double.NEGATIVE_INFINITY,
                EMPTY + " / " + EMPTY, null);
    }

    /** With nullDenominatorProducesNull -2 divided by Paris' empty cell is empty, while 1 / 0 stays plus infinity
     * and 6 / 3 is 2. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void withTheSwitch(Art art) throws Exception {
        SmallWorld nulls = world().config(ConfigConstants.NULL_DENOMINATOR_PRODUCES_NULL, true);
        expect(nulls, art, "", "-2 / " + EMPTY, null, "1 / 0", Double.POSITIVE_INFINITY, "6 / 3", 2);
    }
}
