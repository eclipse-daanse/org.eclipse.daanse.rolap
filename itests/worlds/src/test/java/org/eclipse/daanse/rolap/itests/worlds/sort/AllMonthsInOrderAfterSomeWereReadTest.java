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
package org.eclipse.daanse.rolap.itests.worlds.sort;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Cube Sales with a Time dimension of Year, Quarter and Month over the twelve months of 2024 and 2025 (the month
 * level is keyed by the month number and named by the month) and the measure Amount, with sales in seven of the
 * months. A first query reads only some of the months of 2024, the non-empty ones of the third quarter except July.
 * A later query for all months of 2024 still gives them in their own order, January to December: reading part of the
 * members first does not disturb the order of the rest.
 */
@NoQuestion("checks the order of months read after a part of them")
class AllMonthsInOrderAfterSomeWereReadTest {

    static final String TIME = """
            time_id,year,quarter,month_number,month
            202401,2024,Q1,1,January
            202402,2024,Q1,2,February
            202403,2024,Q1,3,March
            202404,2024,Q2,4,April
            202405,2024,Q2,5,May
            202406,2024,Q2,6,June
            202407,2024,Q3,7,July
            202408,2024,Q3,8,August
            202409,2024,Q3,9,September
            202410,2024,Q4,10,October
            202411,2024,Q4,11,November
            202412,2024,Q4,12,December
            202501,2025,Q1,1,January
            202502,2025,Q1,2,February
            202503,2025,Q1,3,March
            202504,2025,Q2,4,April
            202505,2025,Q2,5,May
            202506,2025,Q2,6,June
            202507,2025,Q3,7,July
            202508,2025,Q3,8,August
            202509,2025,Q3,9,September
            202510,2025,Q4,10,October
            202511,2025,Q4,11,November
            202512,2025,Q4,12,December
            """;

    /** Jena's sales: 2024 January 10, April 20, July 40, October 80; 2025 January 15, April 25, July 45. */
    static final String SALES = """
            time_id,amount
            202401,10
            202404,20
            202407,40
            202410,80
            202501,15
            202504,25
            202507,45
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("month_number", ValueKind.INTEGER)
                        .column("month", ValueKind.STRING))
                .table("sales", t -> t.column("time_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("time", TIME).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Time", d -> d.time().hierarchy(h -> h.allMember("All Years")
                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                        .level("Year", l -> l.kind(LevelKind.TIME_YEARS).column(time.columnNamed("year")))
                        .level("Quarter", l -> l.kind(LevelKind.TIME_QUARTERS).column(time.columnNamed("quarter")))
                        .level("Month", l -> l.kind(LevelKind.TIME_MONTHS).columns(new LevelColumns(
                                List.of(time.columnNamed("month_number")), time.columnNamed("month"), null, null,
                                List.of(), null)))))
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

    /** After a query read only the months of Q3 except July, a later query of all months of 2024 still lists them
     * from January to December. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void januaryToDecember(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            open.execute("SELECT {[Measures].[Amount]} ON 0, NON EMPTY Except([Time].[Time].[2024].[Q3].Children,"
                    + " {[Time].[Time].[2024].[Q3].[July]}) ON 1 FROM [Sales]");
            assertThat(SmallWorld.names(open.execute("SELECT {} ON 0, Descendants([Time].[Time].[2024],"
                    + " [Time].[Time].[Month])"
                    + " ON 1 FROM [Sales]"), 1)).containsExactly("January", "February", "March", "April", "May", "June",
                            "July", "August", "September", "October", "November", "December");
        }
    }
}
