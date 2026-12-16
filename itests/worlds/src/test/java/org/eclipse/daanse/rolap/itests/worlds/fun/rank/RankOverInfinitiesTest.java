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
package org.eclipse.daanse.rolap.itests.worlds.fun.rank;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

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
 * Rank by a value ranks plus infinity first, not a number next, the finite values downwards, minus infinity second
 * to last and empty last: Jena (1/0) 1, Weimar (0/0) 2, Los Angeles (7) 3, Munich (5) 4, Erfurt (-1/0) 5, Paris 6.
 */
@NoQuestion("engineered values: checks a rank over infinities and the empty")
class RankOverInfinitiesTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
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
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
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

    /** Rank puts plus infinity (Jena) first, NaN (Weimar) second, then Los Angeles 7 third, Munich 5 fourth,
     * minus infinity (Erfurt) fifth and the empty Paris last: 6, 4, 5, 1, 2, 3 in the order Paris, Munich,
     * Erfurt, Jena, Weimar, Los Angeles. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyCity(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[V] AS CASE [Geo].[Geo].CurrentMember.Name"
                + " WHEN \"Jena\" THEN 1 / 0 WHEN \"Erfurt\" THEN -1 / 0 WHEN \"Weimar\" THEN 0 / 0"
                + " WHEN \"Munich\" THEN 5 WHEN \"Los Angeles\" THEN 7 ELSE NULL END"
                + " MEMBER [Measures].[R] AS Rank([Geo].[Geo].CurrentMember, [Geo].[Geo].[City].Members,"
                + " [Measures].[V])"
                + " SELECT {[Measures].[R]} ON 0, [Geo].[Geo].[City].Members ON 1 FROM [Sales]");
        List<String> cities = SmallWorld.names(result, 1);
        assertThat(cities).containsExactly("Paris", "Munich", "Erfurt", "Jena", "Weimar", "Los Angeles");
        List<Double> ranks = new ArrayList<>();
        for (int i = 0; i < cities.size(); i++) {
            ranks.add(SmallWorld.number(result, 0, i));
        }
        assertThat(ranks).containsExactly(6.0, 4.0, 5.0, 1.0, 2.0, 3.0);
    }
}
