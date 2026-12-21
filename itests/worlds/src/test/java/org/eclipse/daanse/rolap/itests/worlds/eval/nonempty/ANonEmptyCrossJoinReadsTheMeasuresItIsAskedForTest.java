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
 * NonEmptyCrossJoin checks emptiness with the measures of the query, not with the default one: under a measure fixed
 * to Rock, the cities crossed with Jazz keep Munich and Jena, whose Rock sales the measure reads, and drop Erfurt,
 * whose only sale is Jazz; under the plain amount only Erfurt's Jazz sale keeps its city. A measure that fixes members
 * is read at its cells: fixed at All Geo or at Munich it has a value at every city, fixed at Weimar at none, and a
 * measure beside it keeps its own rows.
 */
class ANonEmptyCrossJoinReadsTheMeasuresItIsAskedForTest {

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
                .description("Sales, one record per sale, by place and genre.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .dimension("Genre", d -> d.description("The genre of what was sold.")
                        .hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount"))))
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

    /** Under a measure fixed to Rock, the cities crossed with Jazz keep Munich and Jena, whose Rock sales
     * it reads, and drop Erfurt, whose only sale is Jazz. */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void theFixedMemberCounts(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Rock Amount] AS ([Measures].[Amount],"
                + " [Genre].[Genre].[Rock]) SELECT {[Measures].[Rock Amount]} ON 0,"
                + " NonEmptyCrossJoin([Geo].[Geo].[City].Members, {[Genre].[Genre].[Jazz]}) ON 1 FROM [Sales]");
        assertThat(firsts(result)).containsExactly("Munich", "Jena");
    }

    /** Under the plain Amount only Erfurt, who sold Jazz, stays beside Jazz. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aPlainMeasureReadsTheCell(Art art) throws Exception {
        String shortQuestion = "Amount of the cities that sold Jazz";
        String longQuestion = """
                Show the Amount of every combination of every city with Jazz that has sales.
                """;
        String typedQuestion = "jazz amount per city";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       NonEmptyCrossJoin([Geo].[Geo].[City].Members, {[Genre].[Genre].[Jazz]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(firsts(result)).containsExactly("Erfurt");
    }

    /** F, the amount at a member of the places, on the columns, over a crossing on the rows. */
    private static String fixedAt(String member, String crossing) {
        return "WITH MEMBER [Measures].[F] AS ([Measures].[Amount], " + member + ") SELECT {[Measures].[F]} ON 0, "
                + crossing + " ON 1 FROM [Sales]";
    }

    /**
     * A measure fixed at the top of the hierarchy the crossing reads by a level has a value at every member of that
     * level: F, the amount at All Geo, is Rock's 90 (Jena's 10 and Munich's 80) at every city, so the cities crossed
     * with Rock are Munich, Erfurt, Jena and Weimar. The facts at each pair would give Munich and Jena alone.
     */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMeasureFixedAtAllGeoGivesEveryCityItsValue(Art art) throws Exception {
        Result result = ask(art, fixedAt("[Geo].[Geo].[All Geo]",
                "NonEmptyCrossJoin([Geo].[Geo].[City].Members, {[Genre].[Genre].[Rock]})"));
        assertThat(firsts(result)).containsExactly("Munich", "Erfurt", "Jena", "Weimar");
        assertThat(column(result, 0)).containsExactly(90.0, 90.0, 90.0, 90.0);
    }

    /**
     * A city fixed in the measure gives every child the crossing reads its value: F, Munich's amount, is 80 beside All
     * Genres at Erfurt, Jena and Weimar, the cities of Thuringia, Weimar without a sale of its own among them. The
     * facts at each pair would drop Weimar.
     */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityFixedInTheMeasureGivesEveryChildItsValue(Art art) throws Exception {
        Result result = ask(art, fixedAt("[Geo].[Geo].[Germany].[Bavaria].[Munich]",
                "NonEmptyCrossJoin([Geo].[Geo].[Germany].[Thuringia].Children,"
                        + " Ascendants([Genre].[Genre].[All Genres]))"));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Erfurt", "All Genres"),
                List.of("Jena", "All Genres"), List.of("Weimar", "All Genres"));
        assertThat(column(result, 0)).containsExactly(80.0, 80.0, 80.0);
    }

    /**
     * A measure beside one that fixes members keeps its own rows: F, the highest amount of the cities of Bavaria, has
     * a value at Rock alone, 80, while the amount beside it reads the row's own place -- Jazz 40, Pop 20, Rock 90 -- so
     * NON EMPTY keeps all three genres, alone and crossed with Germany. The amount checked in Bavaria as well would
     * keep Rock only.
     */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMeasureBesideTheFixingOneKeepsItsOwnRows(Art art) throws Exception {
        for (String rows : new String[] { "[Genre].[Genre].[Genre].Members",
                "{[Geo].[Geo].[Germany]} * [Genre].[Genre].[Genre].Members" }) {
            Result result = ask(art, "WITH MEMBER [Measures].[F] AS Max([Geo].[Geo].[Germany].[Bavaria].Children,"
                    + " [Measures].[Amount]) SELECT {[Measures].[F], [Measures].[Amount]} ON 0, NON EMPTY " + rows
                    + " ON 1 FROM [Sales]");
            assertThat(SmallWorld.names(result, 1)).as(rows).containsExactly("Jazz", "Pop", "Rock");
            assertThat(column(result, 0)).as(rows).containsExactly(null, null, 80.0);
            assertThat(column(result, 1)).as(rows).containsExactly(40.0, 20.0, 90.0);
        }
    }

    /**
     * A measure fixed at a city without sales is empty at every cell, and NonEmptyCrossJoin keeps no pair under it: F,
     * Weimar's amount, leaves none of the cities crossed with the genres and none of the genres beside All Geo, where
     * the facts at each pair would keep four and three. Fixed at Munich, which sold Rock alone, the genres beside All
     * Geo keep Rock, 80.
     */
    @NoQuestion("checks the rules of NON EMPTY inside the engine, natively and not")
    @ParameterizedTest
    @EnumSource(Art.class)
    void aMeasureFixedAtACityWithoutSalesEmptiesTheCrossing(Art art) throws Exception {
        String beside = "NonEmptyCrossJoin([Genre].[Genre].[Genre].Members, [Geo].[Geo].[(All)].Members)";
        for (String crossing : new String[] {
                "NonEmptyCrossJoin([Geo].[Geo].[City].Members, [Genre].[Genre].[Genre].Members)", beside }) {
            Result result = ask(art, fixedAt("[Geo].[Geo].[Germany].[Thuringia].[Weimar]", crossing));
            assertThat(SmallWorld.tuples(result, 1)).as(crossing).isEmpty();
        }
        Result munich = ask(art, fixedAt("[Geo].[Geo].[Germany].[Bavaria].[Munich]", beside));
        assertThat(SmallWorld.tuples(munich, 1)).containsExactly(List.of("Rock", "All Geo"));
        assertThat(SmallWorld.number(munich, 0, 0)).isEqualTo(80.0);
    }

    /** The numbers of a column down the rows, an empty cell as null. */
    private static List<Double> column(Result result, int column) {
        List<Double> numbers = new ArrayList<>();
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            numbers.add(SmallWorld.number(result, column, row));
        }
        return numbers;
    }

    /** The first member of each tuple on the rows. */
    private static List<String> firsts(Result result) {
        return SmallWorld.tuples(result, 1).stream().map(t -> t.get(0)).toList();
    }
}
