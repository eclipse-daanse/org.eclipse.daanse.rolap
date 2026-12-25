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
package org.eclipse.daanse.rolap.itests.worlds.calc;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * In the virtual cube Shop over Sales and Staff, Team reaches Staff alone. A calculated team member that stands for
 * the All member of Team -- as a member, a bracketed tuple, a tuple with the measure, StrToMember or StrToTuple --
 * gives the amount of Sales nothing with ignoreMeasureForNonJoiningDimension, and the full 110 without it.
 */
@NoQuestion("checks how values are converted and calculated")
class AnAllMemberOfTheOtherCubeTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            4,Germany,Thuringia,Weimar
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Jazz
            """;

    /** Jena sold Rock for 30, Munich Jazz for 80. */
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

    /** Erfurt's front team plays Rock, 5 people; Munich's back team Jazz, 12. Weimar has neither. */
    static final String STAFF = """
            geo_id,genre_id,team_id,headcount
            2,1,1,5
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

    /** Shop draws from Sales and Staff, ignoring no dimension; its default measure adds both. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        TableDef team = world.table("team");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.description("Where the shop stands, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of what was sold or worked on.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .dimension("Team", d -> d.description("The team a person on the staff works in.")
                        .hierarchy(h -> h.allMember("All Teams")
                        .rows(RelationalSource.Table.of(team), team.columnNamed("team_id"))
                        .level("Team", l -> l.column(team.columnNamed("team")))))
                .cube("Sales", c -> c.description("Sales of the shops, one record per sale, by place and genre.")
                        .dimension("Geo").dimension("Genre").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount"))))
                .cube("Staff", c -> c.description("Staff of the shops, one record per place, genre and team.")
                        .dimension("Geo").dimension("Genre").dimension("Team")
                        .facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .join("Genre", UsageJoin.by(staff.columnNamed("genre_id")))
                        .join("Team", UsageJoin.by(staff.columnNamed("team_id")))
                        .measure("Headcount", m -> m.description("Number of people on the staff, summed.")
                                .column(staff.columnNamed("headcount"))))
                .virtualCube("Shop", v -> v
                        .description("Sales and staff of the shops together, by place, genre and team.")
                        .cube("Sales", false).cube("Staff", false)
                        .dimension("Geo").dimension("Genre").dimension("Team")
                        .measure("Sales", "Amount").measure("Staff", "Headcount")
                        .calculatedMember("Both", "[Measures].[Amount] + [Measures].[Headcount]",
                                mm -> mm.description("Amount sold plus the number of people on the staff."))
                        .defaultMeasure("Both"))
                .build();
    }

    private static final String[] FORMS = { "[Team].[Team].[All Teams]", "([Team].[Team].[All Teams])",
            "([Team].[Team].[All Teams], [Measures].[Amount])", "StrToMember('[Team].[Team].[All Teams]')",
            "StrToTuple('([Team].[Team].[All Teams])', [Team].[Team])" };

    private static List<Double> amounts(Art art, boolean ignore) throws Exception {
        SmallWorld world = world().config(ConfigConstants.IGNORE_MEASURE_FOR_NON_JOINING_DIMENSION, ignore);
        StringBuilder mdx = new StringBuilder("WITH");
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < FORMS.length; i++) {
            mdx.append(" MEMBER [Team].[Team].[F").append(i).append("] AS ").append(FORMS[i]);
            rows.append(i == 0 ? "" : ", ").append("[Team].[Team].[F").append(i).append(']');
        }
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute(mdx + " SELECT {[Measures].[Amount]} ON 0, {" + rows + "} ON 1 FROM [Shop]");
            List<Double> amounts = new ArrayList<>();
            for (int i = 0; i < FORMS.length; i++) {
                amounts.add(SmallWorld.number(result, 0, i));
            }
            return amounts;
        }
    }

    /** With ignoreMeasureForNonJoiningDimension a calculated Team member standing for the All member gives the
     * Sales amount nothing, in each of the five forms, because Team does not join Sales. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nothingWithTheSwitch(Art art) throws Exception {
        assertThat(amounts(art, true)).containsOnlyNulls();
    }

    /** Without ignoreMeasureForNonJoiningDimension a calculated Team member standing for the All member leaves
     * the Sales amount at the full 110, in each of the five forms. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFullAmountWithoutIt(Art art) throws Exception {
        assertThat(amounts(art, false)).containsOnly(110.0);
    }
}
