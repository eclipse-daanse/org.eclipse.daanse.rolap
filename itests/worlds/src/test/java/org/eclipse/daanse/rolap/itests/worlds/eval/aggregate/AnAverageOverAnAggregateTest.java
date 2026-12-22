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
package org.eclipse.daanse.rolap.itests.worlds.eval.aggregate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * An average over an aggregate is the sum over the count of the set's facts, not the mean of the members' means:
 * Jena's 10 and 20 with Weimar's 5 average 35 / 3, where the two means 15 and 5 would give 10; an empty set reads
 * an empty cell.
 */
class AnAverageOverAnAggregateTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    /** Jena sold to Anna 10 and Ben 20, Erfurt to Ben 40 and Clara 80, Weimar to Anna 5, Munich to Dora 160. */
    static final String SALES = """
            geo_id,customer,amount
            1,Anna,10
            1,Ben,20
            2,Ben,40
            2,Clara,80
            3,Anna,5
            4,Dora,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("customer", ValueKind.STRING)
                        .column("amount", ValueKind.INTEGER)))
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Customers", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("customer")))
                .measure("Average", m -> m.aggregator(AggregatorDef.Standard.AVG).column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** The average over Jena and Weimar is the sum over the count of the facts, 35 / 3, not the mean of the
     * means 15 and 5, which would be 10. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jenaAndWeimar(Art art) throws Exception {
        String shortQuestion = "Average of Jena and Weimar combined";
        String longQuestion = """
                Define a place named Jena and Weimar that combines Jena and Weimar. Show the Average of Jena and Weimar.
                """;
        String typedQuestion = "avg jena weimar together";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Jena and Weimar] AS
                        Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                   [Geo].[Geo].[Germany].[Thuringia].[Weimar]})
                SELECT {[Measures].[Average]} ON COLUMNS,
                       {[Geo].[Geo].[Jena and Weimar]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isCloseTo(35.0 / 3, within(1e-9));
    }

    /** The average over an aggregate of the empty set is an empty cell. */
    @NoQuestion("checks an aggregate of an empty set")
    @ParameterizedTest
    @EnumSource(Art.class)
    void anEmptySet(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Geo].[Geo].[Nowhere] AS Aggregate({})"
                + " SELECT {[Measures].[Average]} ON 0, {[Geo].[Geo].[Nowhere]} ON 1 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0, 0)).isNull();
    }
}
