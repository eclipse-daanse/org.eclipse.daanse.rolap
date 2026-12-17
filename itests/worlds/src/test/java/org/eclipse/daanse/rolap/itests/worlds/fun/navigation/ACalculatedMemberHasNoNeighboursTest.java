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
package org.eclipse.daanse.rolap.itests.worlds.fun.navigation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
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
 * A calculated member that aggregates members of a level stands among none of them: its PrevMember, NextMember,
 * Lag and Lead are the null member, Lag(0) is the member itself -- as Analysis Services answers for a member
 * aggregating two calendar years.
 */
@NoQuestion("a table of edge cases over a calculated place, compared with Analysis Services")
class ACalculatedMemberHasNoNeighboursTest {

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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .calculatedMember("X", "Aggregate({[Geo].[Geo].[Germany], [Geo].[Geo].[France]})",
                        m -> m.hierarchy("[Geo].[Geo]")))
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

    private static final String X = "[Geo].[Geo].[X]";

    /** Each call written over X, and the server's answer. */
    private static final String[][] CASES = {
            { "X.PrevMember IS NULL", "true" },
            { "X.NextMember IS NULL", "true" },
            { "X.Lag(2) IS NULL", "true" },
            { "X.Lag(0) IS X", "true" },
            { "X.Lead(1) IS NULL", "true" } };

    /** A calculated member that aggregates members of a level has no PrevMember, NextMember, Lag or Lead (the
     * null member), while Lag(0) is the member itself, as Analysis Services answers. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void asAnalysisServices(Art art) throws Exception {
        String[][] names = { { "X", X } };
        StringBuilder mdx = new StringBuilder("WITH");
        StringBuilder columns = new StringBuilder();
        for (int i = 0; i < CASES.length; i++) {
            String call = CASES[i][0];
            for (String[] name : names) {
                call = call.replaceAll("\\b" + name[0] + "\\b", Matcher.quoteReplacement(name[1]));
            }
            mdx.append(" MEMBER [Measures].[E").append(i).append("] AS ").append(call);
            columns.append(i == 0 ? "" : ", ").append("[Measures].[E").append(i).append(']');
        }
        Result result = ask(world(), art, mdx + " SELECT {" + columns + "} ON 0 FROM [Sales]");
        Map<String, String> wrong = new LinkedHashMap<>();
        for (int i = 0; i < CASES.length; i++) {
            Object value = SmallWorld.value(result, i);
            String expected = CASES[i][1];
            boolean same = expected.equals("true") || expected.equals("false")
                    ? Boolean.valueOf(expected).equals(value)
                    : value instanceof Number number
                            && Math.abs(number.doubleValue() - Double.parseDouble(expected)) < 1e-9;
            if (!same) {
                wrong.put(CASES[i][0], value + " (Analysis Services " + expected + ")");
            }
        }
        assertThat(wrong).isEmpty();
    }
}
