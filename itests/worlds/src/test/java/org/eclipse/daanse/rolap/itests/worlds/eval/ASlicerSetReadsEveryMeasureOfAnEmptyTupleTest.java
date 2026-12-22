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

import java.util.List;
import java.util.stream.IntStream;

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
 * Under a slicer that stands for a set, NonEmptyCrossJoin keeps a tuple with facts under some member of the set and
 * drops one without, however many measures the query asks for. Each cell is a roll-up over the slicer's members; a
 * roll-up over a cell not loaded yet is not loaded either. Answered as NaN, it was a number to the check of emptiness,
 * which then read one measure per pass and gave up after ten
 * ("Failed to load all aggregations after 10 passes").
 *
 * <p>Twelve measures read the one amount. Jena sold Rock in 2024 for 10 and in 2025 for 20; Weimar sold nothing.
 */
@NoQuestion("checks a set in the slicer over an empty pair")
class ASlicerSetReadsEveryMeasureOfAnEmptyTupleTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Weimar
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            """;

    static final String YEAR = """
            year
            2024
            2025
            """;

    static final String SALES = """
            geo_id,genre_id,year,amount
            1,1,2024,10
            1,1,2025,20
            """;

    static final List<String> MEASURES = IntStream.rangeClosed(1, 12).mapToObj(i -> "Sales " + i).toList();

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("year", t -> t.column("year", ValueKind.INTEGER))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("year", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("genre", GENRE).csv("year", YEAR).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef genre = world.table("genre");
        TableDef year = world.table("year");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> {
            c.dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                    .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                    .level("Country", l -> l.column(geo.columnNamed("country")))
                    .level("State", l -> l.column(geo.columnNamed("state")))
                    .level("City", l -> l.column(geo.columnNamed("city")))))
                    .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                            .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                            .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                    .dimension("Year", d -> d.hierarchy(h -> h.allMember("All Years")
                            .rows(RelationalSource.Table.of(year), year.columnNamed("year"))
                            .level("Year", l -> l.column(year.columnNamed("year")))))
                    .facts(RelationalSource.Table.of(sales))
                    .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                    .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                    .join("Year", UsageJoin.by(sales.columnNamed("year")));
            MEASURES.forEach(name -> c.measure(name, m -> m.column(sales.columnNamed("amount"))));
        }).build();
    }

    private static Result rowsUnderBothYears(SmallWorld.Opened open, String city) {
        String measures = String.join(", ", MEASURES.stream().map(m -> "[Measures].[" + m + "]").toList());
        return open.execute("SELECT {" + measures + "} ON 0, NonEmptyCrossJoin({[Geo].[Geo].[Germany].[Thuringia].["
                + city + "]}, {[Genre].[Genre].[Rock]}) ON 1 FROM [Sales]"
                + " WHERE {[Year].[Year].[2024], [Year].[Year].[2025]}");
    }

    /** Under a slicer of two years, NonEmptyCrossJoin drops Weimar, which has no sales, and leaves no row. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityWithoutSalesLeavesNoRow(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            assertThat(rowsUnderBothYears(open, "Weimar").getAxes()[1].getPositions()).isEmpty();
        }
    }

    /** Jena's row stays, and each of the twelve measures reads the amount summed over both years, 10 + 20 =
     * 30. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aCityWithSalesShowsEveryMeasureSummedOverBothYears(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = rowsUnderBothYears(open, "Jena");
            assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("Jena", "Rock"));
            for (int column = 0; column < MEASURES.size(); column++) {
                assertThat(SmallWorld.number(result, column, 0)).as(MEASURES.get(column)).isEqualTo(30.0);
            }
        }
    }
}
