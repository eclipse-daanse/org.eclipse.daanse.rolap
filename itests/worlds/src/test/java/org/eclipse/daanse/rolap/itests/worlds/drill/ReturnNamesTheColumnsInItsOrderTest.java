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
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.function.Function;
import java.util.ArrayList;

/**
 * Cube Sales with a Geo hierarchy of Country, State and City over six places and the measure Amount; Jena has two sales
 * rows, 30 and 10. A DRILLTHROUGH statement with a RETURN clause gives exactly the fields it names, in the order it
 * names them and labelled by their names: RETURN Amount, City gives the labels Amount and City and the rows (30, Jena)
 * and (10, Jena). Without RETURN the columns are the measures of the drilled measure group first, then one column per
 * dimension of the group at its key level, named as RETURN would name them; here also Amount, then City.
 */
class ReturnNamesTheColumnsInItsOrderTest {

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
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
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

    /**
     * A RETURN gives exactly the fields it names in its order, labelled Amount and City: Jena's two sales are 30
     * and 10.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void amountThenCity(Art art) throws Exception {
        String shortQuestion = "Rows behind the Amount of Jena: Amount and city";
        String longQuestion = """
                List the rows behind the Amount of Jena, with the columns Amount and City.
                """;
        String typedQuestion = "jena rows, amount first then city";
        String mdx = """
                DRILLTHROUGH
                SELECT {[Measures].[Amount]} ON COLUMNS
                FROM [Sales]
                WHERE [Geo].[Geo].[Germany].[Thuringia].[Jena]
                RETURN [Measures].[Amount], [Geo].[Geo].[City]
                """;
        List<List<Object>> rows = drill(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(rows.get(0)).isEqualTo(List.of("Amount", "City"));
        assertThat(rows.subList(1, rows.size())).containsExactlyInAnyOrder(List.of(30.0, "Jena"), List.of(10.0, "Jena"));
    }

}
