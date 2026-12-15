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
package org.eclipse.daanse.rolap.itests.worlds.fun.statistics;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
 * A cube Sales with a Geo dimension (Country, State, City) and the measure Amount: Jena 10, Erfurt 20, Weimar 30,
 * Munich 40, Los Angeles 50, and Paris without a sale. Percentile over the non-empty cities at 0 is the smallest
 * amount, 10, and at 100 the largest, 50. Beyond either end it stays there without an error: -5 gives 10 and 150
 * gives 50.
 */
@NoQuestion("checks a percentile at and beyond its ends")
class PercentileAtItsEndsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 10, Erfurt 20, Weimar 30, Munich 40, Los Angeles 50; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,10
            2,20
            3,30
            4,40
            6,50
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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("The amount of a sale.").column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Percentile at 0 is the smallest Amount 10 and at 100 the largest 50; at -5 and at 150 it stays at 10 and
     * 50 without an error. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void zeroHundredAndBeyond(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[P0] AS"
                + " Percentile(NonEmpty([Geo].[Geo].[City].Members, {[Measures].[Amount]}), [Measures].[Amount], 0)"
                + " MEMBER [Measures].[P100] AS Percentile(NonEmpty([Geo].[Geo].[City].Members, {[Measures].[Amount]}),"
                + " [Measures].[Amount], 100)"
                + " MEMBER [Measures].[Below] AS Percentile(NonEmpty([Geo].[Geo].[City].Members,"
                + " {[Measures].[Amount]}), [Measures].[Amount], -5)"
                + " MEMBER [Measures].[Above] AS Percentile(NonEmpty([Geo].[Geo].[City].Members,"
                + " {[Measures].[Amount]}), [Measures].[Amount], 150)"
                + " SELECT {[Measures].[P0], [Measures].[P100], [Measures].[Below], [Measures].[Above]} ON 0"
                + " FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(10.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(50.0);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(10.0);
        assertThat(SmallWorld.number(result, 3)).isEqualTo(50.0);
    }
}
