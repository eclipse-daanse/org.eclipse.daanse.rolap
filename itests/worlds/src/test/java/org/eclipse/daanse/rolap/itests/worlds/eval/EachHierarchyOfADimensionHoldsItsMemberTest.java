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
 * Two hierarchies of one dimension each hold a member of their own in the context: with Thuringia in the slicer and
 * the cities on the rows, the state hierarchy stands at Thuringia, the city hierarchy at each row's city.
 */
@NoQuestion("checks two hierarchies of one dimension, each holding its own place")
class EachHierarchyOfADimensionHoldsItsMemberTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,80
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
                .dimension("Geo", d -> d
                        .hierarchy("Geo", h -> h.allMember("All Geo")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                                .level("State", l -> l.column(geo.columnNamed("state")))
                                .level("City", l -> l.column(geo.columnNamed("city"))))
                        .hierarchy("City", h -> h.allMember("All Cities")
                                .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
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

    /** With Thuringia in the slicer and the cities on the rows, the state hierarchy reads Thuringia while
     * the city hierarchy reads each row's city, here Jena; the rows are Erfurt and Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void stateFromTheSlicerCityFromTheRow(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[State] AS [Geo].[Geo].CurrentMember.Name"
                + " MEMBER [Measures].[City] AS [Geo].[City].CurrentMember.Name"
                + " SELECT {[Measures].[State], [Measures].[City]} ON 0, [Geo].[City].[City].Members ON 1 FROM [Sales]"
                + " WHERE [Geo].[Geo].[Thuringia]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Erfurt", "Jena");
        assertThat(SmallWorld.value(result, 0, 1)).isEqualTo("Thuringia");
        assertThat(SmallWorld.value(result, 1, 1)).isEqualTo("Jena");
    }
}
