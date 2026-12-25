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
package org.eclipse.daanse.rolap.itests.worlds.fun.branch;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import java.util.stream.IntStream;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A number as the condition of IIf or CASE is true unless it is 0, constant, as a double expression or as a cell;
 * an empty condition is false; in Filter a number decides alike: Amount less 30 keeps every city but Jena, Paris too,
 * whose empty Amount less 30 is -30 (an empty operand counts as 0 in a difference).
 */
class ANumberAsAConditionTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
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
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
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

    @ParameterizedTest
    @EnumSource(Art.class)
    void constantsAndCells(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Half] AS 0.5 MEMBER [Measures].[Minus] AS -1"
                + " MEMBER [Measures].[A] AS IIf(0.5, 1, 2) MEMBER [Measures].[B] AS IIf(-1, 1, 2)"
                + " MEMBER [Measures].[C] AS IIf(0, 1, 2) MEMBER [Measures].[D] AS IIf([Measures].[Half], 1, 2)"
                + " MEMBER [Measures].[E] AS IIf([Measures].[Minus], 1, 2)"
                + " MEMBER [Measures].[F] AS CASE WHEN [Measures].[Half] THEN 1 ELSE 2 END"
                + " MEMBER [Measures].[G] AS IIf([Measures].[Amount], 1, 2)"
                + " SELECT {[Measures].[A], [Measures].[B], [Measures].[C], [Measures].[D], [Measures].[E],"
                + " [Measures].[F], [Measures].[G]} ON 0 FROM [Sales] WHERE [Geo].[Geo].[France]");
        assertThat(IntStream.range(0, 7).mapToObj(i -> SmallWorld.number(result, i)).toList())
                .containsExactly(1.0, 1.0, 2.0, 1.0, 1.0, 1.0, 2.0);
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void inFilter(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, Filter([Geo].[Geo].[City].Members,"
                + " [Measures].[Amount] - 30) ON 1 FROM [Sales]"), 1))
                .containsExactly("Paris", "Munich", "Erfurt", "Weimar", "Los Angeles");
    }
}
