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
package org.eclipse.daanse.rolap.itests.worlds.fun.set;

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
 * Two hierarchies of one dimension read the same rows: EXISTING keeps the cities of the other hierarchy that share
 * rows with the slicer's state, and an axis of the other hierarchy keeps only those.
 */
@NoQuestion("checks how two hierarchies of one dimension narrow each other")
class ExistingAcrossTwoHierarchiesOfADimensionTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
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
        // one dimension, two hierarchies over the same rows: the states with their cities, and the cities alone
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

    /** With Thuringia of one hierarchy in the slicer, EXISTING over the cities of the other hierarchy counts 3. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void existingFindsThuringiasCitiesInTheOtherHierarchy(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Cities] AS Count(EXISTING [Geo].[City].[City].Members)"
                + " SELECT {[Measures].[Cities]} ON 0 FROM [Sales] WHERE [Geo].[Geo].[Thuringia]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(3.0);
    }

    /** With Thuringia in the slicer, an axis of Jena and Munich of the other hierarchy keeps only Jena (30). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theAxisKeepsOnlyTheCitiesOfTheState(Art art) throws Exception {
        // auto-exists as Analysis Services: the slicer's state narrows an axis of the other hierarchy to its rows
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, {[Geo].[City].[Jena], [Geo].[City].[Munich]} ON 1"
                + " FROM [Sales] WHERE [Geo].[Geo].[Thuringia]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Jena");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(30.0);
    }
}
