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
package org.eclipse.daanse.rolap.itests.worlds.eval.solveorder;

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
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Two sums of different hierarchies with negative solve orders, one of them over a filter by amount: the filter runs
 * in the context of the higher. Cities above 25 over every genre -- Munich, Erfurt, Jena -- sum to 150 when the city
 * sum is higher; when the genre sum is higher each genre filters its own cities -- Munich's Rock 80, Erfurt's Jazz 40
 * -- and the sum is 120.
 */
@NoQuestion("checks which of two sums of negative solve order works out the other")
class AFilterInTheContextOfTheHigherSolveOrderTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            3,Jazz
            """;

    /** Jena Rock 10 and Pop 20, Erfurt Jazz 40, Munich Rock 80; Weimar nothing. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,10
            1,2,20
            2,3,40
            4,1,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The filter runs in the context of the higher solve order: with the city sum higher, the cities above
     * 25 (Munich, Erfurt, Jena) sum to 150; with the genre sum higher each genre filters its own cities,
     * Munich's Rock 80 and Erfurt's Jazz 40, and the sum is 120. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void bothOrders(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "WITH MEMBER [Geo].[Geo].[Big] AS"
                + " Sum(Filter([Geo].[Geo].[City].Members, [Measures].[Amount] > 25)), SOLVE_ORDER = -1"
                + " MEMBER [Genre].[Genre].[Every] AS Sum([Genre].[Genre].[Genre].Members), SOLVE_ORDER = -2"
                + " SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE ([Geo].[Geo].[Big],"
                + " [Genre].[Genre].[Every])"), 0)).isEqualTo(150.0);
        assertThat(SmallWorld.number(ask(art, "WITH MEMBER [Geo].[Geo].[Big] AS"
                + " Sum(Filter([Geo].[Geo].[City].Members, [Measures].[Amount] > 25)), SOLVE_ORDER = -2"
                + " MEMBER [Genre].[Genre].[Every] AS Sum([Genre].[Genre].[Genre].Members), SOLVE_ORDER = -1"
                + " SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE ([Geo].[Geo].[Big],"
                + " [Genre].[Genre].[Every])"), 0)).isEqualTo(120.0);
    }
}
