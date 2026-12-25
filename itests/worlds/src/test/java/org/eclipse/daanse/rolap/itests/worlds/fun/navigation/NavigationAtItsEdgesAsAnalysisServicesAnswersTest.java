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
package org.eclipse.daanse.rolap.itests.worlds.fun.navigation;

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
 * Navigation at the edges of a hierarchy answers as Analysis Services does: before the first member and past a leaf
 * there is nothing, the All member is its own only sibling, a distance of nought is the member itself, LastPeriods of
 * nought is empty and of -1 the member, a leaf's descendants at any distance are the leaf, and a distance past the
 * bottom gives the bottom. F is the first city here and the first product there, Top the All member, C a member two
 * levels above the leaves; the answers are counts and truths.
 */
@NoQuestion("a table of edge cases compared with Analysis Services")
class NavigationAtItsEdgesAsAnalysisServicesAnswersTest {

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

    /** Navigation at the edges answers as Analysis Services does: nothing before the first member or past a leaf,
     * the All member is its own only sibling, a distance of 0 is the member itself, LastPeriods of 0 is empty. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void asAnalysisServices(Art art) throws Exception {
        Result result = ask(art, "WITH"
                + " MEMBER [Measures].[N0] AS Count({[Geo].[Geo].[City].Members.Item(0).PrevMember})"
                + " MEMBER [Measures].[N1] AS Count({[Geo].[Geo].[City].Members.Item(0).Lag(1)})"
                + " MEMBER [Measures].[N2] AS Count({[Geo].[Geo].[City].Members.Item(0).Lead(-1)})"
                + " MEMBER [Measures].[N3] AS Count({[Geo].[Geo].[City].Members.Item(0).Lag(1000)})"
                + " MEMBER [Measures].[N4] AS Count({[Geo].[Geo].[All Geo].Lag(0)})"
                + " MEMBER [Measures].[N5] AS Count([Geo].[Geo].[City].Members.Item(0).Siblings) ="
                + " Count([Geo].[Geo].[City].Members.Item(0).Parent.Children)"
                + " MEMBER [Measures].[N6] AS Count([Geo].[Geo].[All Geo].Siblings)"
                + " MEMBER [Measures].[N7] AS Count({[Geo].[Geo].[All Geo].Parent})"
                + " MEMBER [Measures].[N8] AS Count({[Geo].[Geo].[City].Members.Item(0).FirstChild})"
                + " MEMBER [Measures].[N9] AS Count([Geo].[Geo].[City].Members.Item(0).Children)"
                + " MEMBER [Measures].[N10] AS Ancestor([Geo].[Geo].[City].Members.Item(0), 0) IS"
                + " [Geo].[Geo].[City].Members.Item(0)"
                + " MEMBER [Measures].[N11] AS Count(Ascendants([Geo].[Geo].[City].Members.Item(0))) ="
                + " [Geo].[Geo].[City].Members.Item(0).Level.Ordinal + 1"
                + " MEMBER [Measures].[N12] AS Count(Descendants([Geo].[Geo].[City].Members.Item(0), 0))"
                + " MEMBER [Measures].[N13] AS Count(LastPeriods(0, [Geo].[Geo].[City].Members.Item(0)))"
                + " MEMBER [Measures].[N14] AS Count(LastPeriods(-1, [Geo].[Geo].[City].Members.Item(0)))"
                + " MEMBER [Measures].[N15] AS Cousin([Geo].[Geo].[City].Members.Item(0),"
                + " [Geo].[Geo].[City].Members.Item(0).Parent) IS [Geo].[Geo].[City].Members.Item(0)"
                + " MEMBER [Measures].[N16] AS Count({[Geo].[Geo].[City].Members.Item(0) :"
                + " [Geo].[Geo].[City].Members.Item(0)})"
                + " MEMBER [Measures].[N17] AS"
                + " Count({[Geo].[Geo].[City].Members.Item(Count([Geo].[Geo].[City].Members) - 1) :"
                + " [Geo].[Geo].[City].Members.Item(0)}) = Count({[Geo].[Geo].[City].Members.Item(0) :"
                + " [Geo].[Geo].[City].Members.Item(Count([Geo].[Geo].[City].Members) - 1)})"
                + " MEMBER [Measures].[N18] AS Count(Descendants([Geo].[Geo].[All Geo],"
                + " [Geo].[Geo].[City].Members.Item(0).Level)) ="
                + " Count([Geo].[Geo].[City].Members.Item(0).Level.Members)"
                + " MEMBER [Measures].[N19] AS Count(Descendants([Geo].[Geo].[City].Members.Item(0), 1))"
                + " MEMBER [Measures].[N20] AS Count(Descendants([Geo].[Geo].[City].Members.Item(0),, LEAVES))"
                + " MEMBER [Measures].[N21] AS Count(Descendants([Geo].[Geo].[All Geo],, LEAVES)) ="
                + " Count([Geo].[Geo].[City].Members.Item(0).Level.Members)"
                + " MEMBER [Measures].[N22] AS Count([Geo].[Geo].[City].Members.Item(0).Parent.Children) ="
                + " Count(Descendants([Geo].[Geo].[City].Members.Item(0).Parent, 1))"
                + " MEMBER [Measures].[N23] AS [Geo].[Geo].[City].Members.Item(0).Parent IS"
                + " Ancestor([Geo].[Geo].[City].Members.Item(0), 1)"
                + " MEMBER [Measures].[N24] AS Count({Ancestor([Geo].[Geo].[City].Members.Item(0), 10)})"
                + " MEMBER [Measures].[N25] AS Count(Descendants([Geo].[Geo].[City].Members.Item(0), 2))"
                + " MEMBER [Measures].[N26] AS Count(Descendants([Geo].[Geo].[City].Members.Item(0), 1, SELF))"
                + " MEMBER [Measures].[N27] AS Count(Descendants([Geo].[Geo].[City].Members.Item(0), 1, AFTER))"
                + " MEMBER [Measures].[N28] AS Count(Descendants([Geo].[Geo].[Country].Members.Item(0), 3)) ="
                + " Count(Descendants([Geo].[Geo].[Country].Members.Item(0), 2))"
                + " SELECT {[Measures].[N0], [Measures].[N1], [Measures].[N2], [Measures].[N3],"
                + " [Measures].[N4], [Measures].[N5], [Measures].[N6], [Measures].[N7], [Measures].[N8],"
                + " [Measures].[N9], [Measures].[N10], [Measures].[N11], [Measures].[N12], [Measures].[N13],"
                + " [Measures].[N14], [Measures].[N15], [Measures].[N16], [Measures].[N17], [Measures].[N18],"
                + " [Measures].[N19], [Measures].[N20], [Measures].[N21], [Measures].[N22], [Measures].[N23],"
                + " [Measures].[N24], [Measures].[N25], [Measures].[N26], [Measures].[N27], [Measures].[N28]}"
                + " ON 0 FROM [Sales]");
        // each call, written over the first member F, the last L and the All member Top, with the server's answer
        String[][] cases = {
                { "Count({F.PrevMember})", "0" }, { "Count({F.Lag(1)})", "0" }, { "Count({F.Lead(-1)})", "0" },
                { "Count({F.Lag(1000)})", "0" }, { "Count({Top.Lag(0)})", "1" },
                { "Count(F.Siblings) = Count(F.Parent.Children)", "true" }, { "Count(Top.Siblings)", "1" },
                { "Count({Top.Parent})", "0" }, { "Count({F.FirstChild})", "0" }, { "Count(F.Children)", "0" },
                { "Ancestor(F, 0) IS F", "true" }, { "Count(Ascendants(F)) = F.Level.Ordinal + 1", "true" },
                { "Count(Descendants(F, 0))", "1" }, { "Count(LastPeriods(0, F))", "0" },
                { "Count(LastPeriods(-1, F))", "1" }, { "Cousin(F, F.Parent) IS F", "true" },
                { "Count({F : F})", "1" }, { "Count({L : F}) = Count({F : L})", "true" },
                { "Count(Descendants(Top, F.Level)) = Count(F.Level.Members)", "true" },
                { "Count(Descendants(F, 1))", "1" }, { "Count(Descendants(F,, LEAVES))", "1" },
                { "Count(Descendants(Top,, LEAVES)) = Count(F.Level.Members)", "true" },
                { "Count(F.Parent.Children) = Count(Descendants(F.Parent, 1))", "true" },
                { "F.Parent IS Ancestor(F, 1)", "true" }, { "Count({Ancestor(F, 10)})", "0" },
                { "Count(Descendants(F, 2))", "1" }, { "Count(Descendants(F, 1, SELF))", "1" },
                { "Count(Descendants(F, 1, AFTER))", "0" },
                { "Count(Descendants(C, 3)) = Count(Descendants(C, 2))", "true" } };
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
