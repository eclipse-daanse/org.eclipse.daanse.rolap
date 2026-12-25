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
package org.eclipse.daanse.rolap.itests.worlds.fun.convert;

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
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The number functions of VBA answer as Analysis Services does:
 * Round, CInt and CLng round half to even, Int floors and Fix truncates, Val reads up to the first sign that is no
 * number and skips blanks, CDbl reads grouped digits, Str of a positive number has no leading blank there, CStr
 * writes a truth value as -1 and a sum in fifteen digits.
 */
@NoQuestion("checks conversions at their edges")
class TheNumberFunctionsOfVbaAsAnalysisServicesAnswersTest {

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

    /** The VBA number functions answer as Analysis Services does: Round(2.5) 2 and Round(3.5) 4 (half to even),
     * Int(-2.5) -3, Fix(-2.5) -2, Val("12abc") 12, Hex(255) FF, CDbl("1,234.5") 1234.5, CStr(1 = 1) -1. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void asAnalysisServices(Art art) throws Exception {
        Result result = ask(art, "WITH"
                + " MEMBER [Measures].[V0] AS Round(2.5)"
                + " MEMBER [Measures].[V1] AS Round(3.5)"
                + " MEMBER [Measures].[V2] AS Round(-2.5)"
                + " MEMBER [Measures].[V3] AS Round(2.675, 2)"
                + " MEMBER [Measures].[V4] AS CInt(2.5)"
                + " MEMBER [Measures].[V5] AS CInt(3.5)"
                + " MEMBER [Measures].[V6] AS Int(-2.5)"
                + " MEMBER [Measures].[V7] AS Fix(-2.5)"
                + " MEMBER [Measures].[V8] AS Val(\"12abc\")"
                + " MEMBER [Measures].[V9] AS Val(\"  1 2 3\")"
                + " MEMBER [Measures].[V10] AS Val(\"&H10\")"
                + " MEMBER [Measures].[V11] AS Val(\"1e2\")"
                + " MEMBER [Measures].[V12] AS Sgn(-0.5)"
                + " MEMBER [Measures].[V13] AS Abs(-3)"
                + " MEMBER [Measures].[V14] AS Sqr(16)"
                + " MEMBER [Measures].[V15] AS Hex(255)"
                + " MEMBER [Measures].[V16] AS Oct(8)"
                + " MEMBER [Measures].[V17] AS Str(12)"
                + " MEMBER [Measures].[V18] AS CBool(\"true\")"
                + " MEMBER [Measures].[V19] AS CDbl(\"1,234.5\")"
                + " MEMBER [Measures].[V20] AS CLng(2.5)"
                + " MEMBER [Measures].[V21] AS CLng(-2.5)"
                + " MEMBER [Measures].[V22] AS CStr(1.5)"
                + " MEMBER [Measures].[V23] AS CStr(0.1 + 0.2)"
                + " MEMBER [Measures].[V24] AS CStr(1 = 1)"
                + " SELECT {[Measures].[V0], [Measures].[V1], [Measures].[V2], [Measures].[V3],"
                + " [Measures].[V4], [Measures].[V5], [Measures].[V6], [Measures].[V7], [Measures].[V8],"
                + " [Measures].[V9], [Measures].[V10], [Measures].[V11], [Measures].[V12], [Measures].[V13],"
                + " [Measures].[V14], [Measures].[V15], [Measures].[V16], [Measures].[V17], [Measures].[V18],"
                + " [Measures].[V19], [Measures].[V20], [Measures].[V21], [Measures].[V22], [Measures].[V23],"
                + " [Measures].[V24]} ON 0 FROM [Sales]");
        // each call with what Analysis Services answers
        String[][] cases = {
                { "Round(2.5)", "2.0" }, { "Round(3.5)", "4.0" }, { "Round(-2.5)", "-2.0" },
                { "Round(2.675, 2)", "2.68" }, { "CInt(2.5)", "2" }, { "CInt(3.5)", "4" }, { "Int(-2.5)", "-3.0" },
                { "Fix(-2.5)", "-2.0" }, { "Val(\"12abc\")", "12.0" }, { "Val(\"  1 2 3\")", "123.0" },
                { "Val(\"&H10\")", "16.0" }, { "Val(\"1e2\")", "100.0" }, { "Sgn(-0.5)", "-1" }, { "Abs(-3)", "3.0" },
                { "Sqr(16)", "4.0" }, { "Hex(255)", "FF" }, { "Oct(8)", "10" }, { "Str(12)", "12" },
                { "CBool(\"true\")", "true" }, { "CDbl(\"1,234.5\")", "1234.5" }, { "CLng(2.5)", "2" },
                { "CLng(-2.5)", "-2" }, { "CStr(1.5)", "1.5" }, { "CStr(0.1 + 0.2)", "0.3" }, { "CStr(1 = 1)", "-1" } };
        Map<String, String> wrong = new LinkedHashMap<>();
        for (int i = 0; i < cases.length; i++) {
            Object value = SmallWorld.value(result, i);
            // numbers compare by value: Fix and Int answer an integer here, a double there (TypeName Double)
            boolean same = value instanceof Number number && cases[i][1].matches("-?[0-9.]+")
                    ? number.doubleValue() == Double.parseDouble(cases[i][1])
                    : String.valueOf(value).equals(cases[i][1]);
            if (!same) {
                wrong.put(cases[i][0], value + " (Analysis Services " + cases[i][1] + ")");
            }
        }
        assertThat(wrong).isEmpty();
    }
}
