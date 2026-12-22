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
 * Cube Sales with a Geo hierarchy of Country, State and City over four places and the measures Amount, Customers
 * (distinct count) and Average; Jena sold to Anna 10 and Ben 20, Erfurt to Ben 40 and Clara 80, Weimar to Anna 5,
 * Munich to Dora 160. A calculated member of the Geo hierarchy defined as Aggregate over a set takes the measure's
 * own aggregator over the members of the set: Jena and Erfurt together read 150 (30 + 120). Aggregate over a set that
 * holds only the default member reads the all value, 315.
 */
class AnAggregateOfASetSumsItsMembersTest {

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
                .description("Sales to buyers, one record per sale, by place from country down to city.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount")))
                .measure("Customers", m -> m.description("Number of different buyers, each counted once.")
                        .aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("customer")))
                .measure("Average", m -> m.description("Average amount of a single sale.")
                        .aggregator(AggregatorDef.Standard.AVG).column(sales.columnNamed("amount"))))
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

    /** A member aggregating Jena and Erfurt gives 150. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jenaAndErfurt(Art art) throws Exception {
        String shortQuestion = "Amount of Jena and Erfurt combined";
        String longQuestion = """
                Define a place named Jena and Erfurt that combines Jena and Erfurt. Show the Amount of Jena and Erfurt.
                """;
        String typedQuestion = "jena and erfurt amount as one";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Jena and Erfurt] AS
                        Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                   [Geo].[Geo].[Germany].[Thuringia].[Erfurt]})
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       {[Geo].[Geo].[Jena and Erfurt]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(150.0);
    }

    /**
     * A distinct count aggregated over a TopCount of the all level counts the four buyers Anna, Ben, Clara and Dora
     * once each: the all level has no column, and the TopCount is the evaluator's, not an error.
     */
    @NoQuestion("checks an aggregate over a TopCount of the all level")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aDistinctCountOverATopCountOfTheAllLevel(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Buyers] AS Aggregate(TopCount([Geo].[Geo].[(All)].Members,"
                + " 5, [Measures].[Amount]), [Measures].[Customers]) SELECT {[Measures].[Buyers]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.error(result, 0)).as("the cell is no error").isNull();
        assertThat(SmallWorld.number(result, 0)).isEqualTo(4.0);
    }

    /** An aggregate of the default member alone reads the all value, 315. */
    @NoQuestion("checks an aggregate of the default place alone")
    @ParameterizedTest
    @EnumSource(Art.class)
    void theDefaultMemberAlone(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Geo].[Geo].[Everything] AS Aggregate({[Geo].[Geo].DefaultMember})"
                + " SELECT {[Measures].[Amount]} ON 0, {[Geo].[Geo].[Everything]} ON 1 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(315.0);
    }
}
