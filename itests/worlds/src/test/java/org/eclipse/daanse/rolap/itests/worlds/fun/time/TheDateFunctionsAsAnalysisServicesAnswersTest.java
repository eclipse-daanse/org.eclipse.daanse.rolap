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
package org.eclipse.daanse.rolap.itests.worlds.fun.time;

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
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The date functions answer as Analysis Services does: DateAdd keeps
 * to the month's last day, DateDiff counts the borders it crosses, DatePart and Weekday count from Sunday, DateSerial
 * carries a month or day over. TimeSerial is compared by its clock only: Daanse's time-only values sit on 1970-01-01,
 * the server's on 1899-12-30. A date plus or minus a number moves it by days, a fraction being part of a day, and a
 * date minus a date counts the days between.
 */
@NoQuestion("a table of date functions compared with Analysis Services")
class TheDateFunctionsAsAnalysisServicesAnswersTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** DateAdd, DateDiff, DatePart, Weekday, DateSerial, TimeSerial and date arithmetic answer as Analysis
     * Services does: DateAdd keeps to the month's last day, DateDiff counts the borders it crosses, weekdays
     * count from Sunday. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void asAnalysisServices(Art art) throws Exception {
        Result result = ask(art, "WITH"
                + " MEMBER [Measures].[D0] AS DateAdd(\"m\", 1, CDate(\"2024-01-31\"))"
                + " MEMBER [Measures].[D1] AS DateAdd(\"yyyy\", 1, CDate(\"2024-02-29\"))"
                + " MEMBER [Measures].[D2] AS DateAdd(\"d\", -1, CDate(\"2024-03-01\"))"
                + " MEMBER [Measures].[D3] AS DateAdd(\"q\", 1, CDate(\"2024-11-30\"))"
                + " MEMBER [Measures].[D4] AS DateDiff(\"m\", CDate(\"2024-01-31\"), CDate(\"2024-02-01\"))"
                + " MEMBER [Measures].[D5] AS DateDiff(\"yyyy\", CDate(\"2023-12-31\"), CDate(\"2024-01-01\"))"
                + " MEMBER [Measures].[D6] AS DateDiff(\"d\", CDate(\"2024-03-01\"), CDate(\"2024-02-28\"))"
                + " MEMBER [Measures].[D7] AS DateDiff(\"ww\", CDate(\"2024-01-06\"), CDate(\"2024-01-07\"))"
                + " MEMBER [Measures].[D8] AS DateDiff(\"w\", CDate(\"2024-01-01\"), CDate(\"2024-01-15\"))"
                + " MEMBER [Measures].[D9] AS DatePart(\"ww\", CDate(\"2024-01-01\"))"
                + " MEMBER [Measures].[D10] AS DatePart(\"ww\", CDate(\"2024-12-31\"))"
                + " MEMBER [Measures].[D11] AS DatePart(\"y\", CDate(\"2024-12-31\"))"
                + " MEMBER [Measures].[D12] AS DatePart(\"w\", CDate(\"2024-03-03\"))"
                + " MEMBER [Measures].[D13] AS Weekday(CDate(\"2024-03-03\"))"
                + " MEMBER [Measures].[D14] AS Weekday(CDate(\"2024-03-03\"), 2)"
                + " MEMBER [Measures].[D15] AS Year(CDate(\"2024-03-05\"))"
                + " MEMBER [Measures].[D16] AS Month(CDate(\"2024-03-05\"))"
                + " MEMBER [Measures].[D17] AS Day(CDate(\"2024-03-05\"))"
                + " MEMBER [Measures].[D18] AS Hour(CDate(\"2024-03-05 14:30:15\"))"
                + " MEMBER [Measures].[D19] AS DateSerial(2024, 13, 1)"
                + " MEMBER [Measures].[D20] AS DateSerial(2024, 3, 0)"
                + " MEMBER [Measures].[D21] AS Hour(TimeSerial(0, 90, 0))"
                + " MEMBER [Measures].[D22] AS Minute(TimeSerial(0, 90, 0))"
                + " MEMBER [Measures].[D23] AS DateValue(\"2024-03-05 14:30\")"
                + " MEMBER [Measures].[D24] AS CDate(\"2024-03-05\") + 1"
                + " MEMBER [Measures].[D25] AS CDate(\"2024-03-05\") - 1"
                + " MEMBER [Measures].[D26] AS CDate(\"2024-03-05\") + 0.5"
                + " MEMBER [Measures].[D27] AS CDate(\"2024-03-05\") - CDate(\"2024-03-01\")"
                + " MEMBER [Measures].[D28] AS 1 + CDate(\"2024-03-05\")"
                + " MEMBER [Measures].[D29] AS CDate(\"2024-03-05\") > CDate(\"2024-03-01\")"
                + " SELECT {[Measures].[D0], [Measures].[D1], [Measures].[D2], [Measures].[D3],"
                + " [Measures].[D4], [Measures].[D5], [Measures].[D6], [Measures].[D7], [Measures].[D8],"
                + " [Measures].[D9], [Measures].[D10], [Measures].[D11], [Measures].[D12], [Measures].[D13],"
                + " [Measures].[D14], [Measures].[D15], [Measures].[D16], [Measures].[D17], [Measures].[D18],"
                + " [Measures].[D19], [Measures].[D20], [Measures].[D21], [Measures].[D22], [Measures].[D23],"
                + " [Measures].[D24], [Measures].[D25], [Measures].[D26], [Measures].[D27], [Measures].[D28],"
                + " [Measures].[D29]} ON 0 FROM [Sales]");
        // each call with what Analysis Services answers
        String[][] cases = {
                { "DateAdd(\"m\", 1, CDate(\"2024-01-31\"))", "2024-02-29T00:00:00" },
                { "DateAdd(\"yyyy\", 1, CDate(\"2024-02-29\"))", "2025-02-28T00:00:00" },
                { "DateAdd(\"d\", -1, CDate(\"2024-03-01\"))", "2024-02-29T00:00:00" },
                { "DateAdd(\"q\", 1, CDate(\"2024-11-30\"))", "2025-02-28T00:00:00" },
                { "DateDiff(\"m\", CDate(\"2024-01-31\"), CDate(\"2024-02-01\"))", "1" },
                { "DateDiff(\"yyyy\", CDate(\"2023-12-31\"), CDate(\"2024-01-01\"))", "1" },
                { "DateDiff(\"d\", CDate(\"2024-03-01\"), CDate(\"2024-02-28\"))", "-2" },
                { "DateDiff(\"ww\", CDate(\"2024-01-06\"), CDate(\"2024-01-07\"))", "1" },
                { "DateDiff(\"w\", CDate(\"2024-01-01\"), CDate(\"2024-01-15\"))", "2" },
                { "DatePart(\"ww\", CDate(\"2024-01-01\"))", "1" },
                { "DatePart(\"ww\", CDate(\"2024-12-31\"))", "53" },
                { "DatePart(\"y\", CDate(\"2024-12-31\"))", "366" },
                { "DatePart(\"w\", CDate(\"2024-03-03\"))", "1" }, { "Weekday(CDate(\"2024-03-03\"))", "1" },
                { "Weekday(CDate(\"2024-03-03\"), 2)", "7" }, { "Year(CDate(\"2024-03-05\"))", "2024" },
                { "Month(CDate(\"2024-03-05\"))", "3" }, { "Day(CDate(\"2024-03-05\"))", "5" },
                { "Hour(CDate(\"2024-03-05 14:30:15\"))", "14" },
                { "DateSerial(2024, 13, 1)", "2025-01-01T00:00:00" },
                { "DateSerial(2024, 3, 0)", "2024-02-29T00:00:00" }, { "Hour(TimeSerial(0, 90, 0))", "1" },
                { "Minute(TimeSerial(0, 90, 0))", "30" },
                { "DateValue(\"2024-03-05 14:30\")", "2024-03-05T00:00:00" },
                { "CDate(\"2024-03-05\") + 1", "2024-03-06T00:00:00" },
                { "CDate(\"2024-03-05\") - 1", "2024-03-04T00:00:00" },
                { "CDate(\"2024-03-05\") + 0.5", "2024-03-05T12:00:00" },
                { "CDate(\"2024-03-05\") - CDate(\"2024-03-01\")", "4" },
                { "1 + CDate(\"2024-03-05\")", "2024-03-06T00:00:00" },
                { "CDate(\"2024-03-05\") > CDate(\"2024-03-01\")", "true" } };
        Map<String, String> wrong = new LinkedHashMap<>();
        for (int i = 0; i < cases.length; i++) {
            Object value = SmallWorld.value(result, i);
            String text = value instanceof LocalDateTime date
                    ? date.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    : value instanceof Number number ? String.valueOf(number.longValue()) : String.valueOf(value);
            if (!text.equals(cases[i][1])) {
                wrong.put(cases[i][0], text + " (Analysis Services " + cases[i][1] + ")");
            }
        }
        assertThat(wrong).isEmpty();
    }
}
