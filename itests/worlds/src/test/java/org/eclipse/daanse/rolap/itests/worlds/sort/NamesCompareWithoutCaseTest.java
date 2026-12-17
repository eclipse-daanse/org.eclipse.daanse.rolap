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
package org.eclipse.daanse.rolap.itests.worlds.sort;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Cube Sales with a Genre dimension whose names are typed in mixed case, rock, Pop and jazz, and the measure Amount.
 * Order by the name of the member, ascending, compares names without regard to case and gives jazz, Pop, rock. A
 * comparison by code point would put Pop first, because the capital P sorts before the lower case letters.
 */
class NamesCompareWithoutCaseTest {

    /** rock, Pop and jazz, as they were typed. */
    static final String GENRE = """
            genre_id,genre
            1,rock
            2,Pop
            3,jazz
            """;

    static final String SALES = """
            genre_id,amount
            1,10
            2,20
            3,40
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("genre_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("genre", GENRE).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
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

    /** Ordered by name the genres compare without regard to case: jazz, Pop, rock; by code point Pop would come
     * first. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void jazzPopRock(Art art) throws Exception {
        String shortQuestion = "The genres sorted by name, names only";
        String longQuestion = """
                List the genres sorted by the name of the genre from A to Z. Show only the names, no values.
                """;
        String typedQuestion = "genres a to z";
        String mdx = """
                SELECT {} ON COLUMNS,
                       Order([Genre].[Genre].[Genre].Members, [Genre].[Genre].CurrentMember.Name, BASC) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("jazz", "Pop", "rock");
    }
}
