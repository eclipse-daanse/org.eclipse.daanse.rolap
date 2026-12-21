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
package org.eclipse.daanse.rolap.itests.worlds.eval.nonempty;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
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
 * NonEmptyCrossJoin in a virtual cube under a slicer member of a dimension the measure of its cells does not reach: the
 * cells show Amount of Sales, which does not reach Team, and Shop empties such a cell, so under the team Front every
 * tuple is empty and none stands -- also when the query defines a measure over Staff, which does reach Team, and
 * shows it nowhere. Headcount shown keeps Jena with Rock, 5.
 */
class ACrossingUnderASlicerItsCellsDoNotReachTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Jazz
            """;

    /** Jena sold Rock for 30, Munich Jazz for 80; sales know no team. */
    static final String SALES = """
            geo_id,genre_id,amount
            1,1,30
            3,2,80
            """;

    static final String TEAM = """
            team_id,team
            1,Front
            2,Back
            """;

    /** The front team of Jena plays Rock, 5 people; the back team of Munich Jazz, 12. */
    static final String STAFF = """
            geo_id,genre_id,team_id,headcount
            1,1,1,5
            3,2,2,12
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER))
                .table("team", t -> t.column("team_id", ValueKind.INTEGER).column("team", ValueKind.STRING))
                .table("staff", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("team_id", ValueKind.INTEGER).column("headcount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("team", TEAM).csv("sales", SALES).csv("staff", STAFF);
    }

    /** Shop draws from Sales and Staff without ignoring a dimension their measures do not reach; Amount comes first. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        TableDef team = world.table("team");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .dimension("Team", d -> d.hierarchy(h -> h.allMember("All Teams")
                        .rows(RelationalSource.Table.of(team), team.columnNamed("team_id"))
                        .level("Team", l -> l.column(team.columnNamed("team")))))
                .cube("Sales", c -> c.dimension("Geo").dimension("Genre").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                        .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .cube("Staff", c -> c.dimension("Geo").dimension("Genre").dimension("Team")
                        .facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .join("Genre", UsageJoin.by(staff.columnNamed("genre_id")))
                        .join("Team", UsageJoin.by(staff.columnNamed("team_id")))
                        .measure("Headcount", m -> m.column(staff.columnNamed("headcount"))))
                .virtualCube("Shop", v -> v.cube("Sales", false).cube("Staff", false)
                        .dimension("Geo").dimension("Genre").dimension("Team")
                        .measure("Sales", "Amount").measure("Staff", "Headcount"))
                .build();
    }

    private static Result ask(Art art, Ask question) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(question);
        }
    }

    static final String CROSSING = "NonEmptyCrossJoin({[Geo].[Geo].[Germany].[Thuringia].[Jena],"
            + " [Geo].[Geo].[Germany].[Bavaria].[Munich]}, {[Genre].[Genre].[Rock]})";
    static final String FRONT = " FROM [Shop] WHERE [Team].[Team].[Front]";

    @ParameterizedTest
    @EnumSource(Art.class)
    void noTupleStandsWhereItsCellsAreEmpty(Art art) throws Exception {
        String shortQuestion = "Rock in Jena and Munich for the Front team";
        String longQuestion = """
                For the team Front, show Jena and Munich each paired with the genre Rock, keeping only the pairs that have values, across the columns.
                """;
        String typedQuestion = "front team jena munich rock non empty";
        String mdx = "SELECT " + CROSSING + " ON 0" + FRONT;
        assertThat(ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx)).getAxes()[0].getPositions()).isEmpty();
        String shortQuestion2 = "Rock in Jena and Munich for the Front team, People defined";
        String longQuestion2 = """
                Define People as the Headcount, then for the team Front show Jena and Munich each paired with Rock, keeping only the pairs that have values, across the columns.
                """;
        String typedQuestion2 = "people=headcount front jena munich rock";
        String mdx2 = "WITH MEMBER [Measures].[People] AS [Measures].[Headcount] SELECT " + CROSSING + " ON 0"
                + FRONT;
        assertThat(ask(art, Ask.of(shortQuestion2, longQuestion2, typedQuestion2, mdx2)).getAxes()[0].getPositions()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theMeasureShownDecides(Art art) throws Exception {
        String shortQuestion = "Headcount of Rock in Jena and Munich for the Front team";
        String longQuestion = """
                For the team Front, show the Headcount of Jena and Munich each paired with Rock, keeping only the pairs that have values, the pairs in the rows.
                """;
        String typedQuestion = "front headcount jena/munich rock";
        String mdx = "SELECT {[Measures].[Headcount]} ON 0, " + CROSSING + " ON 1" + FRONT;
        Result shown = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(shown, 1)).containsExactly(List.of("Jena", "Rock"));
        assertThat(SmallWorld.number(shown, 0, 0)).isEqualTo(5.0);
    }
}
