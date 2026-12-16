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

import org.eclipse.daanse.olap.api.result.Result;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
 * A cube Sales with a Geo dimension (Country, State, City) and the measure Amount: Jena 30, Erfurt 40 and Weimar 5 in
 * Thuringia, Munich 80 in Bavaria, Los Angeles 160, and Paris without a sale. Sum({CurrentMember.FirstSibling :
 * CurrentMember}, Amount) is a running sum over the siblings, that is the cities of one state, so it starts again in
 * each state and ends with the state's sum. Over Descendants of Germany at the City level the rows are Munich 80;
 * Erfurt 40, Jena 70, Weimar 75.
 */
class ARunningSumStartsAgainInEachStateTest {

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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A running sum from the first sibling to the current city starts again in each state: Munich 80; Erfurt 40,
     * Jena 40 + 30 = 70, Weimar 70 + 5 = 75. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void perState(Art art) throws Exception {
        String shortQuestion = "Running sum of Amount within each German state";
        String longQuestion = """
                For every city of Germany, in the order of the geography, show a calculated value named Running: the sum
                of the Amount from the first of the cities of the state the city lies in up to the city, both included.
                """;
        String typedQuestion = "running amount per state, german cities";
        String mdx = """
                WITH
                    MEMBER [Measures].[Running] AS
                        Sum({[Geo].[Geo].CurrentMember.FirstSibling : [Geo].[Geo].CurrentMember}, [Measures].[Amount])
                SELECT {[Measures].[Running]} ON COLUMNS,
                       Descendants([Geo].[Geo].[Germany], [Geo].[Geo].[City]) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Jena", "Weimar");
        List<Double> running = new ArrayList<>();
        for (int row = 0; row < 4; row++) {
            running.add(SmallWorld.number(result, 0, row));
        }
        assertThat(running).containsExactly(80.0, 40.0, 70.0, 75.0);
    }
}
