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

import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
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
 * NON EMPTY over a virtual cube of Sales and Staff keeps a city as soon as one measure of the columns has a value:
 * Munich (both), Erfurt (staff only), Jena (sales only), not Weimar; a team -- a dimension the sales do not reach --
 * empties the amount, so under the front team only Erfurt stays; the calculated default measure adding both decides
 * alike when no measure is named. A formula no cell shows decides nothing, and a measure of one cube that fixes a
 * member is read at its cells.
 */
class NonEmptyOverAVirtualCubeOfTwoTest {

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
                        .measure("Sales", "Amount").measure("Staff", "Headcount")
                        .calculatedMember("Both", "[Measures].[Amount] + [Measures].[Headcount]")
                        .defaultMeasure("Both"))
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

    /** In a virtual cube a city stays under NON EMPTY as soon as one measure has a value: Munich (both),
     * Erfurt (staff only) and Jena (sales only), not Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void oneMeasureSuffices(Art art) throws Exception {
        String shortQuestion = "Amount and Headcount of every city that has either";
        String longQuestion = """
                Show the Amount and the Headcount of every city that has an Amount or a Headcount, in the cube Shop.
                """;
        String typedQuestion = "amount and headcount per city, no empty ones";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Headcount]} ON COLUMNS,
                       NON EMPTY [Geo].[Geo].[City].Members ON ROWS
                FROM [Shop]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Jena");
    }

    /** Under the front team, a dimension the sales do not reach, the Amount alone leaves no city, and with
     * the Headcount beside it only Erfurt stays. */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aForeignMemberEmptiesTheAmount(Art art) throws Exception {
        assertThat(SmallWorld.tuples(ask(art, "SELECT {[Measures].[Amount]} ON 0, NON EMPTY"
                + " [Geo].[Geo].[City].Members ON 1 FROM [Shop]"
                + " WHERE [Team].[Team].[Front]"), 1)).isEmpty();
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount], [Measures].[Headcount]} ON 0, NON"
                + " EMPTY [Geo].[Geo].[City].Members ON 1 FROM [Shop]"
                + " WHERE [Team].[Team].[Front]"), 1)).containsExactly("Erfurt");
    }

    /** When no measure is named, the calculated default measure adding both decides: Munich, Erfurt and
     * Jena stay, and the first value is 92. */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCalculatedDefaultMeasure(Art art) throws Exception {
        Result result = ask(art, "SELECT NON EMPTY [Geo].[Geo].[City].Members ON 1 FROM [Shop]".replace("ON"
                + " 1", "ON 0"));
        assertThat(SmallWorld.names(result, 0)).containsExactly("Munich", "Erfurt", "Jena");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(92.0);
    }

    /** The numbers of the cells along the one axis, an empty cell as null. */
    private static List<Double> cells(Result result) {
        List<Double> numbers = new ArrayList<>();
        for (int i = 0; i < result.getAxes()[0].getPositions().size(); i++) {
            numbers.add(SmallWorld.number(result, i));
        }
        return numbers;
    }

    /**
     * A formula the query defines but no cell shows decides nothing: under the default measure adding both, NON EMPTY
     * keeps Munich 92, Erfurt 5 and Jena 30 -- by city, and by city and genre as Munich's Jazz and the Rock of Erfurt
     * and Jena -- whether the formula names the amount, which Erfurt lacks, or the headcount, which Jena lacks.
     */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aFormulaShownNowhereDecidesNothing(Art art) throws Exception {
        for (String formula : new String[] { "[Measures].[Amount]", "[Measures].[Headcount]" }) {
            String with = "WITH MEMBER [Measures].[F] AS " + formula + " ";
            Result cities = ask(art, with + "SELECT NON EMPTY [Geo].[Geo].[City].Members ON 0 FROM [Shop]");
            assertThat(SmallWorld.names(cities, 0)).as(formula).containsExactly("Munich", "Erfurt", "Jena");
            assertThat(cells(cities)).as(formula).containsExactly(92.0, 5.0, 30.0);
            Result pairs = ask(art, with + "SELECT NON EMPTY CrossJoin([Geo].[Geo].[City].Members,"
                    + " [Genre].[Genre].[Genre].Members) ON 0 FROM [Shop]");
            assertThat(SmallWorld.tuples(pairs, 0)).as(formula).containsExactly(List.of("Munich", "Jazz"),
                    List.of("Erfurt", "Rock"), List.of("Jena", "Rock"));
            assertThat(cells(pairs)).as(formula).containsExactly(92.0, 5.0, 30.0);
        }
    }

    /**
     * A measure of one cube that fixes a member is read at its cells, beside the all level of a dimension the other
     * cube does not reach. With the amount and Back Staff, the headcount of the back team, Munich (80 and 12) and Jena
     * (30, no back team) stand beside All Teams; Erfurt, whose staff is all front team and which sold nothing, does
     * not. With the amount, empty at every team, and the headcount beyond Erfurt's, Back with 12 and Front with 0 stand
     * beside All Geo.
     */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aFixingMeasureOfOneCubeIsReadAtItsCells(Art art) throws Exception {
        Result cities = ask(art, "WITH MEMBER [Measures].[Back Staff] AS ([Measures].[Headcount], [Team].[Team].[Back])"
                + " SELECT {[Measures].[Amount], [Measures].[Back Staff]} ON 0, NON EMPTY CrossJoin("
                + "[Geo].[Geo].[City].Members, [Team].[Team].[(All)].Members) ON 1 FROM [Shop]");
        assertThat(SmallWorld.tuples(cities, 1)).containsExactly(List.of("Munich", "All Teams"),
                List.of("Jena", "All Teams"));
        assertThat(SmallWorld.number(cities, 0, 0)).as("Munich's amount").isEqualTo(80.0);
        assertThat(SmallWorld.number(cities, 1, 0)).as("Munich's back team").isEqualTo(12.0);
        assertThat(SmallWorld.number(cities, 0, 1)).as("Jena's amount").isEqualTo(30.0);
        assertThat(SmallWorld.number(cities, 1, 1)).as("Jena's back team").isNull();
        Result teams = ask(art, "WITH MEMBER [Measures].[Beyond Erfurt] AS [Measures].[Headcount]"
                + " - ([Measures].[Headcount], [Geo].[Geo].[Germany].[Thuringia].[Erfurt])"
                + " SELECT {[Measures].[Amount], [Measures].[Beyond Erfurt]} ON 0, NON EMPTY CrossJoin("
                + "[Team].[Team].[Team].Members, [Geo].[Geo].[(All)].Members) ON 1 FROM [Shop]");
        assertThat(SmallWorld.tuples(teams, 1)).containsExactly(List.of("Back", "All Geo"),
                List.of("Front", "All Geo"));
        assertThat(SmallWorld.number(teams, 0, 0)).as("the amount of Back").isNull();
        assertThat(SmallWorld.number(teams, 1, 0)).as("Back").isEqualTo(12.0);
        assertThat(SmallWorld.number(teams, 1, 1)).as("Front").isEqualTo(0.0);
    }
}
