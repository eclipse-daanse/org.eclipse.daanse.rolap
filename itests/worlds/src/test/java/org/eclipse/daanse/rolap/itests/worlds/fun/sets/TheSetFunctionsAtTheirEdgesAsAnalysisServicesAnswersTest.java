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
package org.eclipse.daanse.rolap.itests.worlds.fun.sets;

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
 * Set functions at the edges of their arguments answer as Analysis Services does: Head, Tail, Subset and TopCount with
 * nought, too many or a negative count, Except, Intersect and Union with and without ALL and as - and +, Generate,
 * Distinct, Rank outside the set, Item past the end. A, B, C and D are four cities here and four product categories
 * there; the answers are counts and positions.
 */
@NoQuestion("a table of set functions at their edges compared with Analysis Services")
class TheSetFunctionsAtTheirEdgesAsAnalysisServicesAnswersTest {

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

    /** Head, Tail, Subset and TopCount with nought, too many or negative counts, Except, Intersect and Union with
     * and without ALL, Distinct, Rank outside the set and Item past the end answer as Analysis Services does. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void asAnalysisServices(Art art) throws Exception {
        Result result = ask(art, "WITH"
                + " MEMBER [Measures].[S0] AS Count(Head({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, -1))"
                + " MEMBER [Measures].[S1] AS Count(Head({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 0))"
                + " MEMBER [Measures].[S2] AS Count(Head({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}))"
                + " MEMBER [Measures].[S3] AS Count(Tail({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 0))"
                + " MEMBER [Measures].[S4] AS Count(Tail({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 10))"
                + " MEMBER [Measures].[S5] AS Count(Subset({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 10))"
                + " MEMBER [Measures].[S6] AS Count(Subset({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 1))"
                + " MEMBER [Measures].[S7] AS Count(Subset({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 1, 0))"
                + " MEMBER [Measures].[S8] AS Count(TopCount({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 0, [Measures].[Amount]))"
                + " MEMBER [Measures].[S9] AS Count(TopCount({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, 10, [Measures].[Amount]))"
                + " MEMBER [Measures].[S10] AS Count(Except({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Erfurt]}))"
                + " MEMBER [Measures].[S11] AS Count(Except({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Erfurt]}, ALL))"
                + " MEMBER [Measures].[S12] AS Count(Intersect({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena]}))"
                + " MEMBER [Measures].[S13] AS Count(Intersect({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena]}, ALL))"
                + " MEMBER [Measures].[S14] AS Count(Union({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}, {[Geo].[Geo].[Germany].[Thuringia].[Jena]}))"
                + " MEMBER [Measures].[S15] AS Count(Union({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}, {[Geo].[Geo].[Germany].[Thuringia].[Jena]}, ALL))"
                + " MEMBER [Measures].[S16] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} + {[Geo].[Geo].[Germany].[Thuringia].[Jena]})"
                + " MEMBER [Measures].[S17] AS Count(Generate({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, {[Geo].[Geo].[Germany].[Thuringia].[Jena]}))"
                + " MEMBER [Measures].[S18] AS Count(Generate({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}, {[Geo].[Geo].[Germany].[Thuringia].[Jena]}, ALL))"
                + " MEMBER [Measures].[S19] AS Count(Distinct({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}))"
                + " MEMBER [Measures].[S20] AS Count(CrossJoin({}, {[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}))"
                + " MEMBER [Measures].[S21] AS Count({})"
                + " MEMBER [Measures].[S22] AS Rank([Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich]})"
                + " MEMBER [Measures].[S23] AS Rank([Geo].[Geo].[Germany].[Thuringia].[Erfurt],"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]})"
                + " MEMBER [Measures].[S24] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " [Geo].[Geo].[France].[Ile-de-France].[Paris]}.Item(10))"
                + " MEMBER [Measures].[S25] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich]}.Item(1))"
                + " MEMBER [Measures].[S26] AS Count(StrToSet(\"{}\"))"
                + " MEMBER [Measures].[S27] AS Count(Order({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Thuringia].[Jena]},"
                + " [Measures].[Amount]))"
                + " MEMBER [Measures].[S28] AS Count(Hierarchize({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Thuringia].[Jena]}))"
                + " MEMBER [Measures].[S29] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena] :"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena]})"
                + " MEMBER [Measures].[S30] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} + {[Geo].[Geo].[Germany].[Bavaria].[Munich]})"
                + " MEMBER [Measures].[S31] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich]} -"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena]})"
                + " MEMBER [Measures].[S32] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} - {[Geo].[Geo].[Germany].[Bavaria].[Munich]})"
                + " MEMBER [Measures].[S33] AS Rank([Geo].[Geo].[Germany].[Bavaria].[Munich],"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia].[Erfurt]} +"
                + " {[Geo].[Geo].[Germany].[Bavaria].[Munich]})"
                + " MEMBER [Measures].[S34] AS Count({[Geo].[Geo].[Germany].[Thuringia].[Jena]} +"
                + " {[Geo].[Geo].[Germany].[Thuringia].[Jena]} + {[Geo].[Geo].[Germany].[Thuringia].[Erfurt]})"
                + " SELECT {[Measures].[S0], [Measures].[S1], [Measures].[S2], [Measures].[S3],"
                + " [Measures].[S4], [Measures].[S5], [Measures].[S6], [Measures].[S7], [Measures].[S8],"
                + " [Measures].[S9], [Measures].[S10], [Measures].[S11], [Measures].[S12], [Measures].[S13],"
                + " [Measures].[S14], [Measures].[S15], [Measures].[S16], [Measures].[S17], [Measures].[S18],"
                + " [Measures].[S19], [Measures].[S20], [Measures].[S21], [Measures].[S22], [Measures].[S23],"
                + " [Measures].[S24], [Measures].[S25], [Measures].[S26], [Measures].[S27], [Measures].[S28],"
                + " [Measures].[S29], [Measures].[S30], [Measures].[S31], [Measures].[S32], [Measures].[S33],"
                + " [Measures].[S34]} ON 0 FROM [Sales]");
        // each call, written over A, B, C, D, the set S of the four and the measure M, with the server's answer
        String[][] cases = {
                { "Count(Head(S, -1))", "0" }, { "Count(Head(S, 0))", "0" }, { "Count(Head(S))", "1" },
                { "Count(Tail(S, 0))", "0" }, { "Count(Tail(S, 10))", "4" }, { "Count(Subset(S, 10))", "0" },
                { "Count(Subset(S, 1))", "3" }, { "Count(Subset(S, 1, 0))", "0" },
                { "Count(TopCount(S, 0, M))", "0" }, { "Count(TopCount(S, 10, M))", "4" },
                { "Count(Except({A, A, B}, {B}))", "1" }, { "Count(Except({A, A, B}, {B}, ALL))", "2" },
                { "Count(Intersect({A, A, B}, {A}))", "1" }, { "Count(Intersect({A, A, B}, {A}, ALL))", "2" },
                { "Count(Union({A, B}, {A}))", "2" }, { "Count(Union({A, B}, {A}, ALL))", "3" },
                { "Count({A, B} + {A})", "2" }, { "Count(Generate(S, {A}))", "1" },
                { "Count(Generate(S, {A}, ALL))", "4" }, { "Count(Distinct({A, A, B}))", "2" },
                { "Count(CrossJoin({}, S))", "0" }, { "Count({})", "0" }, { "Rank(A, {B, C})", "0" },
                { "Rank(B, {B, A, B})", "1" }, { "Count(S.Item(10))", "0" }, { "Count({A, B, C}.Item(1))", "1" },
                { "Count(StrToSet(\"{}\"))", "0" }, { "Count(Order({A, B, A}, M))", "3" },
                { "Count(Hierarchize({A, B, A}))", "3" }, { "Count({A : A})", "1" }, { "Count({A, B} + {C})", "3" },
                { "Count({A, B, C} - {A})", "2" }, { "Count({A, B} - {C})", "2" }, { "Rank(C, {A, B} + {C})", "3" },
                { "Count({A} + {A} + {B})", "2" } };
        Map<String, String> wrong = new LinkedHashMap<>();
        for (int i = 0; i < cases.length; i++) {
            Object value = SmallWorld.value(result, i);
            String text = value instanceof Number number ? String.valueOf(number.longValue()) : String.valueOf(value);
            if (!text.equals(cases[i][1])) {
                wrong.put(cases[i][0], text + " (Analysis Services " + cases[i][1] + ")");
            }
        }
        assertThat(wrong).isEmpty();
    }
}
