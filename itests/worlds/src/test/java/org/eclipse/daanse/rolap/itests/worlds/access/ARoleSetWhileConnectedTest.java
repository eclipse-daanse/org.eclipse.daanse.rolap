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
package org.eclipse.daanse.rolap.itests.worlds.access;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.Access;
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
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.access.Role;

/**
 * A connection under the default role Thuringia sees Thuringia; set to the role Bavaria it sees Bavaria in the next
 * query and in a reader made after, and set back to the default role it sees Thuringia again.
 */
@NoQuestion("checks what a role lets through")
class ARoleSetWhileConnectedTest {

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
        return Olap.catalog("Shop").schema(world.schema()).defaultRole("Thuringia").cube("Sales", c -> c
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
                .role("Thuringia", r -> r.cube("Sales", Access.Cube.ALL, c -> c
                        .hierarchy("[Geo].[Geo]", Access.Hierarchy.CUSTOM, h -> h
                                .member("[Geo].[Geo].[Germany].[Thuringia]", Access.Member.ALL))))
                .role("Bavaria", r -> r.cube("Sales", Access.Cube.ALL, c -> c
                        .hierarchy("[Geo].[Geo]", Access.Hierarchy.CUSTOM, h -> h
                                .member("[Geo].[Geo].[Germany].[Bavaria]", Access.Member.ALL))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Setting a role on an open connection takes effect with the next query: Thuringia only, then Bavaria only,
     * then Thuringia again after the former role is restored. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theNextQueryFollowsTheRole(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Connection connection = open.connection();
            Role standard = connection.getRole();
            assertThat(SmallWorld.names(connection.execute(connection.parseQuery("SELECT {[Measures].[Amount]}"
                    + " ON 0, [Geo].[Geo].[Germany].Children ON 1 FROM [Sales]")), 1))
                    .containsExactly("Thuringia");
            connection.setRole(connection.getCatalog().lookupRole("Bavaria"));
            assertThat(SmallWorld.names(connection.execute(connection.parseQuery("SELECT {[Measures].[Amount]}"
                    + " ON 0, [Geo].[Geo].[Germany].Children ON 1 FROM [Sales]")), 1))
                    .containsExactly("Bavaria");
            assertThat(connection.getCatalogReader().getRole()).isSameAs(connection.getRole());
            connection.setRole(standard);
            assertThat(SmallWorld.names(connection.execute(connection.parseQuery("SELECT {[Measures].[Amount]}"
                    + " ON 0, [Geo].[Geo].[Germany].Children ON 1 FROM [Sales]")), 1))
                    .containsExactly("Thuringia");
        }
    }
}
