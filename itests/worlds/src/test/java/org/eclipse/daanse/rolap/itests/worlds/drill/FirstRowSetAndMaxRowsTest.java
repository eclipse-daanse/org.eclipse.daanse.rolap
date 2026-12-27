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
package org.eclipse.daanse.rolap.itests.worlds.drill;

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
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.function.Function;
import java.util.ArrayList;

/**
 * FIRSTROWSET n starts at row n, counted from 1, and MAXROWS m keeps at most m rows after it: of Thuringia's four
 * sales, FIRSTROWSET 2 MAXROWS 2 gives the second and third, and MAXROWS 0 keeps all.
 */
class FirstRowSetAndMaxRowsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30 and 10, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            1,10
            2,40
            3,5
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .description("Sales, one record per sale, by place from country down to city.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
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

    /** The rows of a DRILLTHROUGH statement, with its column labels as the first row. */
    private static List<List<Object>> drill(Art art, String statement) throws Exception {
        return drill(art, open -> open.drill(statement));
    }

    private static List<List<Object>> drill(Art art, Ask ask) throws Exception {
        return drill(art, open -> open.drill(ask));
    }

    private static List<List<Object>> drill(Art art,
            Function<SmallWorld.Opened, SmallWorld.Rows> run) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            SmallWorld.Rows found = run.apply(open);
            List<List<Object>> rows = new ArrayList<>();
            rows.add(List.copyOf(found.labels()));
            for (List<Object> row : found.values()) {
                rows.add(row.stream().map(v -> v instanceof Number number ? (Object) number.doubleValue() : v)
                        .toList());
            }
            return rows;
        }
    }

    /** MAXROWS 0 keeps every row behind Thuringia's Amount: its four sales 30, 10, 40 and 5. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyRow(Art art) throws Exception {
        String shortQuestion = "Every row behind the Amount of Thuringia";
        String longQuestion = """
                List the rows behind the Amount of Thuringia without a limit, with the column Amount.
                """;
        String typedQuestion = "all underlying rows of thuringia amount";
        String mdx = """
                DRILLTHROUGH MAXROWS 0
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia]
                RETURN [Measures].[Amount]
                """;
        List<List<Object>> rows = drill(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(rows.subList(1, rows.size())).extracting(row -> row.get(0))
                .containsExactlyInAnyOrder(30.0, 10.0, 40.0, 5.0);
    }

    /**
     * FIRSTROWSET 2 with MAXROWS 2 returns the second and third of Thuringia's four sales, the rows 2 and 3 of the
     * unlimited drill-through.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void secondAndThird(Art art) throws Exception {
        List<List<Object>> all = drill(art, Ask.skip("every row, for the part to be compared with",
                "DRILLTHROUGH MAXROWS 0 SELECT {[Measures].[Amount]} ON 0 FROM [Sales]"
                        + " WHERE [Geo].[Geo].[Germany].[Thuringia] RETURN [Measures].[Amount]"));
        String shortQuestion = "The second and third row behind the Amount of Thuringia";
        String longQuestion = """
                List 2 rows behind the Amount of Thuringia, starting at the second row, with the column Amount.
                """;
        String typedQuestion = "thuringia amount rows 2 and 3 only";
        String mdx = """
                DRILLTHROUGH MAXROWS 2 FIRSTROWSET 2
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia]
                RETURN [Measures].[Amount]
                """;
        List<List<Object>> part = drill(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(all).hasSize(5);
        assertThat(part.subList(1, part.size())).isEqualTo(all.subList(2, 4));
    }
}
