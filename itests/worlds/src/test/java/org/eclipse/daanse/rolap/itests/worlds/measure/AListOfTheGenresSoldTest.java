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
package org.eclipse.daanse.rolap.itests.worlds.measure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A text measure with a list aggregator joins the values below a cell with its separator, in their order: Jena sold
 * Pop and Rock, Thuringia Jazz, Pop and Rock.
 */
class AListOfTheGenresSoldTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            """;

    /** Jena sold Rock and Pop, Erfurt Jazz. */
    static final String SALES = """
            geo_id,genre,amount
            1,Rock,10
            1,Pop,20
            2,Jazz,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("genre", ValueKind.STRING)
                        .column("amount", ValueKind.INTEGER)))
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
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                // the genres sold, listed in their order
                .measure("Genres", m -> m.column(sales.columnNamed("genre")).aggregator(new AggregatorDef.TextAgg(false,
                        ", ", null, null, List.of(OrderedColumnDef.ascending(sales.columnNamed("genre")))))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /**
     * A list aggregator joins the genres below a cell with its separator in order: Jena sold "Pop, Rock", Thuringia
     * "Jazz, Pop, Rock".
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jenaAndThuringia(Art art) throws Exception {
        String shortQuestion = "The genres sold in Jena and in Thuringia";
        String longQuestion = """
                Show the Genres of Jena and of Thuringia.
                """;
        String typedQuestion = "which genres sold in jena and thuringia";
        String mdx = """
                SELECT {[Measures].[Genres]} ON COLUMNS,
                       {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[Germany].[Thuringia]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.value(result, 0, 0)).isEqualTo("Pop, Rock");
        assertThat(SmallWorld.value(result, 0, 1)).isEqualTo("Jazz, Pop, Rock");
    }
}
