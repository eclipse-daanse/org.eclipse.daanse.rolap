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
package org.eclipse.daanse.rolap.itests.worlds.eval.nulls;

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
 * A level with a member of an empty key, and a filter that casts every caption to a number after asking IS NULL
 * (MONDRIAN-2643): the member without a key is null, so its caption #null is never cast, and the query keeps the
 * years after 2024 that sold -- 2025 and 2026, not 2027 without a sale.
 */
@NoQuestion("checks empty cells and the place that does not exist")
class AYearWithoutAKeyInACastFilterTest {

    /** The years 2023 to 2027 and a row without a year. */
    static final String TIME = """
            time_id,year
            1,2023
            2,2024
            3,2025
            4,2026
            5,2027
            6,NULL
            """;

    /** Sales in 2023 10, 2024 20, 2025 40, 2026 80 and 160 without a year; 2027 nothing. */
    static final String SALES = """
            time_id,amount
            1,10
            2,20
            3,40
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d.hierarchy(h -> h.allMember("All Years")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                        .level("Year", l -> l.column(time.columnNamed("year")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The member without a key is null, so its caption #null is never cast; the filter keeps the years
     * after 2024 that sold, 2025 and 2026, and not 2027 without a sale. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearsAfter2024(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, Filter([Time].[Time].[Year].Members,"
                + " CASE WHEN [Time].[Time].CurrentMember IS NULL THEN 1 = 0"
                + " ELSE CAST([Time].[Time].CurrentMember.Caption AS INTEGER) > 2024 END"
                + " AND NOT IsEmpty([Measures].[Amount])) ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("2025", "2026");
    }
}
