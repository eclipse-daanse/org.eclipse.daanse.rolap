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
package org.eclipse.daanse.rolap.itests.worlds.eval.nulls;

import static org.assertj.core.api.Assertions.assertThat;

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
 * A sum over the empty set is an empty cell, not 0; under NON EMPTY an axis of nothing has no position and no error,
 * and Filter, CrossJoin and Generate over the empty set give the empty set.
 */
@NoQuestion("checks empty cells and the place that does not exist")
class ASumOverNothingIsEmptyTest {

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

    /** A sum over the empty set is an empty cell, not 0. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void emptyNotZero(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Nothing] AS Sum({}, [Measures].[Amount])"
                + " SELECT {[Measures].[Nothing]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isNull();
    }

    /** Under NON EMPTY an axis of nothing has no position and no error, and the counts of Filter, CrossJoin
     * and Generate over the empty set are each 0. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void emptySetsStayEmpty(Art art) throws Exception {
        assertThat(ask(art, "SELECT {[Measures].[Amount]} ON 0, NON EMPTY Filter([Geo].[Geo].[City].Members, 1"
                + " = 0) ON 1 FROM [Sales]")
                .getAxes()[1].getPositions()).isEmpty();
        Result counts = ask(art, "WITH MEMBER [Measures].[F] AS Count(Filter({}, 1 = 1))"
                + " MEMBER [Measures].[C] AS Count(CrossJoin({}, [Geo].[Geo].[City].Members))"
                + " MEMBER [Measures].[G] AS Count(Generate({}, {[Geo].[Geo].CurrentMember}))"
                + " SELECT {[Measures].[F], [Measures].[C], [Measures].[G]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(counts, 0)).isEqualTo(0.0);
        assertThat(SmallWorld.number(counts, 1)).isEqualTo(0.0);
        assertThat(SmallWorld.number(counts, 2)).isEqualTo(0.0);
    }
}
