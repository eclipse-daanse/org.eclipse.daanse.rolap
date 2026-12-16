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

import java.util.LinkedHashMap;
import java.util.Map;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * In a formula of a calculated measure * between two measures multiplies, bracketed or not, with + 0 or without; as
 * a set expression * is still the cross join.
 */
@NoQuestion("checks the operators at their edges")
class TwoMeasuresTimesEachOtherTest {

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
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop of a small world that sold in a few cities.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k
                        .imports(SmallWorld.VOCABULARY, "geo", Target.in("Sales", ElementType.DIMENSION, "[Geo]"))
                        .imports(SmallWorld.VOCABULARY, "sales",
                                Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the shop sold, by place.")
                .dimension("Geo", d -> d.description("Where a sale was made: country, state and city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount")))
                .measure("Sales", m -> m.description("How many sales were made.")
                        .aggregator(AggregatorDef.Standard.COUNT).column(sales.columnNamed("amount"))))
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

    /** In a formula * between two measures multiplies, bracketed or not, with or without + 0: Thuringia's Amount
     * 75 times its Sales count 3 is 225; as a set expression * still crosses, two measures by three countries
     * make 6. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void multipliesInAFormula(Art art) throws Exception {
        expect(world(), art, " WHERE [Geo].[Geo].[Germany].[Thuringia]",
                "[Measures].[Amount] * [Measures].[Sales]", 225,
                "([Measures].[Amount]) * ([Measures].[Sales])", 225,
                "[Measures].[Amount] * [Measures].[Sales] + 0", 225,
                "Count({[Measures].[Amount], [Measures].[Sales]} * [Geo].[Geo].[Country].Members)", 6);
    }
}
