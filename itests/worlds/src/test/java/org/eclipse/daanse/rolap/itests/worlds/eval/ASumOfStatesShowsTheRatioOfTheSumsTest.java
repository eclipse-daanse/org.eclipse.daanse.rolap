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
 * A sum member with a lower solve order than a ratio measure shows the ratio of the sums; with the higher solve order
 * it shows the sum of the ratios. The formula of the higher solve order wins the cell.
 *
 * <p>Jena sold 3 for 30 (a price of 10), Munich 2 for 80 (a price of 40). Thuringia and Bavaria together: 110 for 5,
 * a price of 22 -- not 10 + 40.
 */
@NoQuestion("checks which of two formulas gives a cell by solve order")
class ASumOfStatesShowsTheRatioOfTheSumsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    static final String SALES = """
            geo_id,amount,quantity
            1,30,3
            4,80,2
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("quantity", ValueKind.INTEGER)))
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Quantity", m -> m.column(sales.columnNamed("quantity"))))
                .build();
    }

    private static Double priceOfBoth(Art art, int sumSolveOrder) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Result result = open.execute("WITH MEMBER [Measures].[Price] AS [Measures].[Amount] /"
                    + " [Measures].[Quantity],"
                    + " SOLVE_ORDER = 10 MEMBER [Geo].[Geo].[Both] AS Sum({[Geo].[Geo].[Germany].[Thuringia],"
                    + " [Geo].[Geo].[Germany].[Bavaria]}), SOLVE_ORDER = " + sumSolveOrder
                    + " SELECT {[Measures].[Price]} ON 0 FROM [Sales] WHERE [Geo].[Geo].[Both]");
            return SmallWorld.number(result, 0);
        }
    }

    /** With the sum member of lower solve order the price of Thuringia and Bavaria is the ratio of the
     * sums, 110 / 5 = 22. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theRatioOfTheSumsUnderTheLowerSolveOrder(Art art) throws Exception {
        assertThat(priceOfBoth(art, 0)).isEqualTo(22.0);
    }

    /** With the sum member of higher solve order the price is the sum of the ratios, 10 + 40 = 50. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSumOfTheRatiosUnderTheHigherSolveOrder(Art art) throws Exception {
        assertThat(priceOfBoth(art, 20)).isEqualTo(50.0);
    }
}
