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
package org.eclipse.daanse.rolap.itests.worlds.eval.aggregate;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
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
 * A sum of whole numbers that leaves the int range is not cut: Jena 2 000 000 000, Erfurt 2 000 000 000 and Weimar 5
 * are Thuringia's 4 000 000 005; the smallest int is the maximum of a city that holds nothing larger.
 */
@NoQuestion("checks sums and extremes beyond the range of an int")
class ASumBeyondTheIntRangeTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena and Erfurt 2 000 000 000 each, Weimar 5, Munich the smallest int. */
    static final String SALES = """
            geo_id,amount
            1,2000000000
            2,2000000000
            3,5
            4,-2147483648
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Most", m -> m.aggregator(AggregatorDef.Standard.MAX).column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Whole numbers beyond the int range are not cut: 2 000 000 000 + 2 000 000 000 + 5 = 4 000 000 005. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void fourBillion(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE"
                + " [Geo].[Geo].[Germany].[Thuringia]"), 0))
                .isEqualTo(4_000_000_005.0);
    }

    /** The maximum of a city that holds nothing larger is the smallest int, -2 147 483 648. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSmallestIntAsAMaximum(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "SELECT {[Measures].[Most]} ON 0 FROM [Sales]"
                + " WHERE [Geo].[Geo].[Germany].[Bavaria]"), 0)).isEqualTo((double) Integer.MIN_VALUE);
    }
}
