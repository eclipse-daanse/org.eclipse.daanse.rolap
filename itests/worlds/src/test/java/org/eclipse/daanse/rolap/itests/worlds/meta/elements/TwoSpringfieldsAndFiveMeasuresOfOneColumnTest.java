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
package org.eclipse.daanse.rolap.itests.worlds.meta.elements;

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
import java.util.ArrayList;
import java.util.List;

/**
 * Two cities of the same name under different states are two members, each with its own cells; one fact column read by
 * five measures gives each its own aggregate: over the USA 3 sales, sum 60, least 10, most 30, average 20.
 */
@NoQuestion("checks the elements of the metadata")
class TwoSpringfieldsAndFiveMeasuresOfOneColumnTest {

    static final String GEO = """
            geo_id,country,state,city
            1,USA,Illinois,Springfield
            2,USA,Missouri,Springfield
            3,USA,Texas,Austin
            """;

    /** Springfield in Illinois 10 and 30, Springfield in Missouri 20. */
    static final String SALES = """
            geo_id,amount
            1,10
            1,30
            2,20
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
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Sales", m -> m.aggregator(AggregatorDef.Standard.COUNT).column(sales.columnNamed("amount")))
                .measure("Least", m -> m.aggregator(AggregatorDef.Standard.MIN).column(sales.columnNamed("amount")))
                .measure("Most", m -> m.aggregator(AggregatorDef.Standard.MAX).column(sales.columnNamed("amount")))
                .measure("Average", m -> m.aggregator(AggregatorDef.Standard.AVG).column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** Two cities named Springfield (Illinois and Missouri) are two members with their own figures: 10+30 = 40
     * and 20. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void twoSpringfields(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, Filter([Geo].[Geo].[City].Members,"
                + " [Geo].[Geo].CurrentMember.Name = \"Springfield\") ON 1 FROM [Sales]");
        assertThat(SmallWorld.tuples(result, 1)).hasSize(2);
        assertThat(List.of(SmallWorld.number(result, 0, 0), SmallWorld.number(result, 0, 1)))
                .containsExactly(40.0, 20.0);
    }

    /** Five measures over one column under the USA: count 3, sum 10+30+20 = 60, minimum 10, maximum 30, average
     * 20. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void fiveMeasures(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Sales], [Measures].[Amount], [Measures].[Least],"
                + " [Measures].[Most],"
                + " [Measures].[Average]} ON 0 FROM [Sales] WHERE [Geo].[Geo].[USA]");
        List<Double> values = new ArrayList<>();
        for (int c = 0; c < 5; c++) {
            values.add(SmallWorld.number(result, c));
        }
        assertThat(values).containsExactly(3.0, 60.0, 10.0, 30.0, 20.0);
    }
}
