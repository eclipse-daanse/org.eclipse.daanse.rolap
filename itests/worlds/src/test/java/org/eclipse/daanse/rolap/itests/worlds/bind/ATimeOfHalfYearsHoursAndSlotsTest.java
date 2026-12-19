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
import java.util.Map;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A time hierarchy of the kinds year, half year, hours and undefined loads; its lowest level, the slots, can be asked;
 * PeriodsToDate on the slots is the slot itself, on the half years it is the slots of its half year up to it.
 */
@NoQuestion("checks how a description binds")
class ATimeOfHalfYearsHoursAndSlotsTest {

    static final String TIME = """
            slot_id,year,half,hour,slot
            1,2025,H1,08,a
            2,2025,H1,08,b
            3,2025,H1,09,a
            4,2025,H1,09,b
            5,2025,H2,14,a
            """;

    /** Slot 08 a 10, slot 09 a 20, slot 14 a 40. */
    static final String SALES = """
            slot_id,amount
            1,10
            3,20
            5,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("slot_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("half", ValueKind.STRING).column("hour", ValueKind.STRING)
                        .column("slot", ValueKind.STRING))
                .table("sales", t -> t.column("slot_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d.time().hierarchy(h -> h.allMember("All Years")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("slot_id"))
                        .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("year")))
                        .level("Half", l -> l.kind(LevelKind.TIME_HALF_YEARS).column(time.columnNamed("half")))
                        .level("Hour", l -> l.kind(LevelKind.TIME_HOURS).column(time.columnNamed("hour")))
                        .level("Slot", l -> l.kind(LevelKind.TIME_UNDEFINED).column(time.columnNamed("slot")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("slot_id")))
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

    private static final String SLOT = "[Time].[Time].[2025].[H1].[09].[a]";

    /**
     * A time hierarchy of years, half years, hours and undefined slots has 5 slots; PeriodsToDate on the slots is
     * the slot itself (1), on the half years the 3 slots of H1 up to slot 09 a, whose sales sum to 10 + 20 = 30.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSlotsAndThePeriodsToDate(Art art) throws Exception {
        expect(world(), art, "", "Count([Time].[Time].[Slot].Members)", 5,
                "Count(PeriodsToDate([Time].[Time].[Slot], " + SLOT + "))", 1,
                "Count(PeriodsToDate([Time].[Time].[Half], " + SLOT + "))", 3,
                "Sum(PeriodsToDate([Time].[Time].[Half], " + SLOT + "), [Measures].[Amount])", 30,
                "([Time].[Time].[2025].[H1].[09], [Measures].[Amount])", 20);
    }
}
