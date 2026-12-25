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
package org.eclipse.daanse.rolap.itests.worlds.fun.statistics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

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
 * The least-squares line of Y = X * X over the amounts 10 to 50: the slope is 60 and the intercept -700, so at 35
 * the line reads 1400; the fit is 3600000 / 3740000, and the correlation 60000 over the root of 1000 times 3740000.
 */
@NoQuestion("an engineered series: checks a regression over a square")
class ARegressionOverTheSquareTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 10, Erfurt 20, Weimar 30, Munich 40, Los Angeles 50; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,10
            2,20
            3,30
            4,40
            6,50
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

    /** For Y = X * X over the amounts 10 to 50, LinRegPoint at 35 is 1400, LinRegR2 is 3600000 / 3740000 and
     * Correlation is 60000 over the root of 1000 * 3740000. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void pointFitAndCorrelation(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Point] AS LinRegPoint(35,"
                + " NonEmpty([Geo].[Geo].[City].Members, {[Measures].[Amount]}), [Measures].[Amount] * [Measures].[Amount],"
                + " [Measures].[Amount])"
                + " MEMBER [Measures].[R2] AS LinRegR2(NonEmpty([Geo].[Geo].[City].Members, {[Measures].[Amount]}),"
                + " [Measures].[Amount] * [Measures].[Amount], [Measures].[Amount])"
                + " MEMBER [Measures].[Correlation] AS Correlation(NonEmpty([Geo].[Geo].[City].Members, {[Measures].[Amount]}),"
                + " [Measures].[Amount] * [Measures].[Amount], [Measures].[Amount])"
                + " SELECT {[Measures].[Point], [Measures].[R2], [Measures].[Correlation]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isCloseTo(1400.0, within(1e-9));
        assertThat(SmallWorld.number(result, 1)).isCloseTo(3600000.0 / 3740000.0, within(1e-12));
        assertThat(SmallWorld.number(result, 2)).isCloseTo(60000.0 / Math.sqrt(1000.0 * 3740000.0), within(1e-12));
    }
}
