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
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.connection.Connection;
import java.util.List;

/**
 * The reader of a role lists the calculated members of the hierarchies the role may see: with Genre closed it names
 * only the member of Geo, for Genre's hierarchy none; without a role it names both.
 */
@NoQuestion("checks what a role lets through")
class TheCalculatedMembersARoleSeesTest {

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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .calculatedMember("Thuringia and Bavaria", "[Geo].[Geo].[Germany].[Thuringia] +"
                        + " [Geo].[Geo].[Germany].[Bavaria]",
                        m -> m.hierarchy("[Geo].[Geo]"))
                .calculatedMember("Rock and Pop", "[Genre].[Genre].[Rock] + [Genre].[Genre].[Pop]",
                        m -> m.hierarchy("[Genre].[Genre]")))
                .role("No genres", r -> r.cube("Sales", Access.Cube.ALL, c -> c
                        .hierarchy("[Geo].[Geo]", Access.Hierarchy.ALL)
                        .hierarchy("[Genre].[Genre]", Access.Hierarchy.NONE)))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The calculated members the reader of {@code role} (none: the default connection) lists, by name. */
    private static List<String> calculated(Art art, String role) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Connection connection = role == null ? open.connection()
                    : open.context().getConnection(new ConnectionProps(
                            List.of(role)));
            return connection.getCatalogReader().getCalculatedMembers().stream()
                    .filter(m -> !m.isMeasure()).map(m -> m.getName()).sorted().toList();
        }
    }

    /** The catalog reader lists both calculated members, Rock and Pop and Thuringia and Bavaria, but for a role
     * that closes Genre only Thuringia and Bavaria. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void onlyOfTheOpenHierarchies(Art art) throws Exception {
        assertThat(calculated(art, null)).containsExactly("Rock and Pop", "Thuringia and Bavaria");
        assertThat(calculated(art, "No genres")).containsExactly("Thuringia and Bavaria");
    }
}
