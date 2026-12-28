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
package org.eclipse.daanse.rolap.itests.worlds.structure;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Cube Sales whose Year dimension has no table of its own: the year is a column of the fact rows (2024 with sales 30
 * and 40, 2025 with 80), and the single level of the dimension is bound to that column. Such a degenerate dimension
 * has the distinct years of the facts as its members, 2024 and 2025, and they read 70 and 80.
 */
class AYearInTheFactsIsADegenerateDimensionTest {

    /** Sales by year, the year written in each fact: 2024 30 and 40, 2025 80. */
    static final String SALES = """
            year,amount
            2024,30
            2024,40
            2025,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("sales", t -> t.column("year", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Year", d -> d.hierarchy(h -> h.allMember("All Years")
                        .level("Year", l -> l.column(sales.columnNamed("year")))))
                .facts(RelationalSource.Table.of(sales))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** The year column of the fact table alone makes a dimension whose members are the distinct years: 2024
     * holds 30 + 40 = 70 and 2025 holds 80.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theYearsOfTheFacts(Art art) throws Exception {
        String shortQuestion = "Amount of every year";
        String longQuestion = """
                Show the Amount of every year.
                """;
        String typedQuestion = "sales per year";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Year].[Year].[Year].Members ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("2024", "2025");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(70.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(80.0);
    }
}
