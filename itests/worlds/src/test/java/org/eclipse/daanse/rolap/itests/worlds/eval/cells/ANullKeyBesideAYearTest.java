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
package org.eclipse.daanse.rolap.itests.worlds.eval.cells;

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
 * A member without a key and the years beside it on one axis each read their own facts: the 160 sold without a
 * year stand at #null, and 2024 keeps its 20.
 */
@NoQuestion("checks how cells are read")
class ANullKeyBesideAYearTest {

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

    /** The member without a key, named #null, reads its own 160, 2024 keeps its 20, and 2027 is empty. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachItsOwn(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, [Time].[Time].[Year].Members ON 1 FROM [Sales]");
        List<String> years = SmallWorld.names(result, 1);
        assertThat(years).contains("#null", "2024");
        assertThat(SmallWorld.number(result, 0, years.indexOf("#null"))).isEqualTo(160.0);
        assertThat(SmallWorld.number(result, 0, years.indexOf("2024"))).isEqualTo(20.0);
        assertThat(SmallWorld.number(result, 0, years.indexOf("2027"))).isNull();
    }
}
