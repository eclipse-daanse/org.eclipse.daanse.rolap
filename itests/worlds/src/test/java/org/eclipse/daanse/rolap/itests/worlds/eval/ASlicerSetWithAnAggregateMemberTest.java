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
package org.eclipse.daanse.rolap.itests.worlds.eval;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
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
 * A slicer set may hold a calculated Aggregate member beside a plain one: Jena and Erfurt aggregated, with Munich,
 * is 150. Two queries one after the other under two sets sharing Jena each show their own sum.
 */
class ASlicerSetWithAnAggregateMemberTest {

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
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A slicer set of the aggregate member "Jena and Erfurt" and Munich gives 30 + 40 + 80 = 150. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void anAggregateMemberInTheSet(Art art) throws Exception {
        String shortQuestion = "Amount of Jena and Erfurt combined, together with Munich";
        String longQuestion = """
                Define a place named Jena and Erfurt that combines Jena and Erfurt. For the place Jena and Erfurt and
                for Munich together, show the Amount.
                """;
        String typedQuestion = "amount: jena+erfurt as one, plus munich";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Jena and Erfurt] AS
                        Aggregate({[Geo].[Geo].[Germany].[Thuringia].[Jena],
                                   [Geo].[Geo].[Germany].[Thuringia].[Erfurt]})
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE {[Geo].[Geo].[Jena and Erfurt], [Geo].[Geo].[Germany].[Bavaria].[Munich]}
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(150.0);
    }

    /** Two queries one after the other keep their own sums: Jena and Erfurt give 70, Jena and Munich give
     * 110. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void twoSetsOneAfterTheOther(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Connection connection = open.connection();
            String amount = "SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE ";
            String jenaAndErfurt = "{[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                    + " [Geo].[Geo].[Germany].[Thuringia].[Erfurt]}";
            String jenaAndMunich = "{[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                    + " [Geo].[Geo].[Germany].[Bavaria].[Munich]}";
            assertThat(SmallWorld.number(connection.execute(connection.parseQuery(amount + jenaAndErfurt)), 0))
                    .isEqualTo(70.0);
            assertThat(SmallWorld.number(connection.execute(connection.parseQuery(amount + jenaAndMunich)), 0))
                    .isEqualTo(110.0);
        }
    }
}
