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
package org.eclipse.daanse.rolap.itests.worlds.structure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.InlineTableDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The rows of a hierarchy may be held by the catalog itself, an inline table: the genres Rock, Pop and Jazz stand
 * in the catalog, the sales in the database, and the cube reads both.
 */
class AnInlineTableHoldsTheGenresTest {

    /** Rock sold 10 and 80, Pop 20, Jazz 40. */
    static final String SALES = """
            genre_id,amount
            1,10
            1,80
            2,20
            3,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("genre_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        // the genres held by the catalog itself, not by the database
        InlineTableDef genres = new InlineTableDef(genre, List.of(List.of(1, "Rock"), List.of(2, "Pop"),
                List.of(3, "Jazz")));
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(new RelationalSource.Inline("genre", genres), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.column(genre.columnNamed("genre")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A hierarchy whose rows are an inline table of the catalog lists Jazz, Pop, Rock and sums Rock's sales to
     * 10 + 80 = 90.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theGenresAndTheirSales(Art art) throws Exception {
        String shortQuestion = "Amount of every genre";
        String longQuestion = """
                Show the Amount of the genres.
                """;
        String typedQuestion = "sales per genre";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Genre].[Genre].[Genre].Members ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jazz", "Pop", "Rock");
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(90.0);
    }
}
