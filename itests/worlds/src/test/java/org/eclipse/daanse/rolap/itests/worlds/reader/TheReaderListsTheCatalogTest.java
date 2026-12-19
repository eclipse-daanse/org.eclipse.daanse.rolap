/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.itests.worlds.reader;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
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
 * Without a role the catalog reader lists every cube of the catalog in the order they were declared -- Sales,
 * Returns and the virtual Both --, for each cube its dimensions, for each dimension its hierarchies and for each
 * hierarchy its levels.
 */
@NoQuestion("checks how members and cells are read")
class TheReaderListsTheCatalogTest {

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

    static final String RETURNS = """
            geo_id,amount
            1,3
            5,7
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER))
                .table("returns", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES).csv("returns", RETURNS);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        TableDef returns = world.table("returns");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d
                        .description("Where the sale or return happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.description("Sales, one record per sale, by place from country down to city.")
                        .dimension("Geo")
                        .facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount")))
                        .calculatedMember("Double", "[Measures].[Amount] * 2",
                                mm -> mm.description("Twice the amount sold.")))
                .cube("Returns", c -> c.description("Goods sent back, one record per return, by place.")
                        .dimension("Geo")
                        .facts(RelationalSource.Table.of(returns))
                        .join("Geo", UsageJoin.by(returns.columnNamed("geo_id")))
                        .measure("Returned", m -> m.description("Amount returned, summed over the returns.")
                                .column(returns.columnNamed("amount")))
                        .calculatedMember("Half", "[Measures].[Returned] / 2",
                                mm -> mm.description("Half the amount returned.")))
                .virtualCube("Both", v -> v.description("Sales and returns together, by place.")
                        .cube("Sales", false).cube("Returns", false).dimension("Geo")
                        .measure("Sales", "Amount").measure("Returns", "Returned")
                        .calculatedMember("Ratio", "[Measures].[Returned] / [Measures].[Amount]",
                                mm -> mm.description("Amount returned as a share of the amount sold.")))
                .build();
    }

    private static Result ask(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The messages of the failure, cause after cause, or "ran" when the statement ran. */
    private static String failure(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            open.execute(mdx);
            return "ran";
        } catch (RuntimeException e) {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                messages.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage()).append('\n');
            }
            return messages.toString();
        }
    }

    /** The reader lists the cubes Sales, Returns and the virtual cube Both, each with the dimensions Measures
     * and Geo, whose one hierarchy has the levels (All), Country, State, City.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void cubesDimensionsHierarchiesAndLevels(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            CatalogReader reader = open.connection().getCatalogReader().withLocus();
            List<Cube> cubes = reader.getCubes();
            assertThat(cubes).extracting(Cube::getName).containsExactly("Sales", "Returns", "Both");
            for (Cube cube : cubes) {
                List<Dimension> dimensions = reader.getCubeDimensions(cube);
                assertThat(dimensions).extracting(Dimension::getName).as(cube.getName())
                        .containsExactly("Measures", "Geo");
                List<Hierarchy> hierarchies = reader.getDimensionHierarchies(dimensions.get(1));
                assertThat(hierarchies).extracting(Hierarchy::getName).as(cube.getName()).containsExactly("Geo");
                assertThat(reader.getHierarchyLevels(hierarchies.get(0))).extracting(Level::getName).as(cube.getName())
                        .containsExactly("(All)", "Country", "State", "City");
            }
        }
    }
}
