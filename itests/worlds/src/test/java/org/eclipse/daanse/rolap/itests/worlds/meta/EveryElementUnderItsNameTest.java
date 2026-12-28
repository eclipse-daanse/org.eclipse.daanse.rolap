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
package org.eclipse.daanse.rolap.itests.worlds.meta;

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
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Cube;

/**
 * A catalog of dimensions with one or two hierarchies, a use of Geo renamed Ship over the same foreign key, and
 * measures of which one is hidden: each dimension, hierarchy and level is found under its name, a hierarchy lists its
 * levels with the All level, Measures.Members lists the visible stored measures in catalog order -- the hidden Secret
 * not, as Analysis Services lists them, nor the calculated Price --, the renamed use is
 * named after the use, [Measures] keeps its name, and a query without axes sums every fact, also the sale of 1000
 * whose place the table lacks (1110).
 */
@NoQuestion("checks the metadata of the catalog")
class EveryElementUnderItsNameTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Bavaria,Munich
            """;

    static final String TIME = """
            time_id,year,quarter,week
            1,2024,Q1,1
            2,2024,Q2,20
            """;

    /** Jena sold 30 in week 1, Munich 80 in week 20; a sale of 1000 names a place geo 9 the table does not have. */
    static final String SALES = """
            geo_id,time_id,amount,quantity
            1,1,30,3
            2,2,80,8
            9,2,1000,1
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("time", t -> t.column("time_id", ValueKind.INTEGER).column("year", ValueKind.INTEGER)
                        .column("quarter", ValueKind.STRING).column("week", ValueKind.INTEGER))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("time_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER).column("quantity", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("time", TIME).csv("sales", SALES);
    }

    /**
     * Geo with one hierarchy of three levels, used as Geo and as Ship over the same foreign key; Time with two
     * hierarchies; three stored measures, one hidden, and a calculated one.
     */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef time = world.table("time");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.dimension("Geo").dimension("Ship", "Geo")
                        .dimension("Time", d -> d
                                .hierarchy("Time", h -> h.allMember("All Periods")
                                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                        .level("Year", l -> l.column(time.columnNamed("year")))
                                        .level("Quarter", l -> l.column(time.columnNamed("quarter"))))
                                .hierarchy("Weekly", h -> h.allMember("All Weeks")
                                        .rows(RelationalSource.Table.of(time), time.columnNamed("time_id"))
                                        .level("Year", l -> l.column(time.columnNamed("year")))
                                        .level("Week", l -> l.column(time.columnNamed("week")))))
                        .facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .join("Ship", UsageJoin.by(sales.columnNamed("geo_id")))
                        .join("Time", UsageJoin.by(sales.columnNamed("time_id")))
                        .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                        .measure("Secret", m -> m.column(sales.columnNamed("amount")).hidden())
                        .measure("Quantity", m -> m.column(sales.columnNamed("quantity")))
                        .calculatedMember("Price", "[Measures].[Amount] / [Measures].[Quantity]"))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The cube lists Measures, Geo, Ship and Time as dimensions; Time has the hierarchies Time and Weekly, Ship
     * reuses Geo's levels (All, Country, State, City) under [Ship].[Geo], and Measures is [Measures]. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void everyNameFindsItsElement(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Cube sales = open.connection().getCatalog().getCubes().get(0);
            assertThat(sales.getDimensions()).extracting(d -> d.getName())
                    .containsExactlyInAnyOrder("Measures", "Geo", "Ship", "Time");
            Dimension time = sales.getDimensions().stream()
                    .filter(d -> d.getName().equals("Time")).findFirst().orElseThrow();
            assertThat(time.getHierarchies()).extracting(h -> h.getName()).containsExactly("Time", "Weekly");
            Dimension ship = sales.getDimensions().stream()
                    .filter(d -> d.getName().equals("Ship")).findFirst().orElseThrow();
            assertThat(ship.getHierarchies().get(0).getUniqueName()).isEqualTo("[Ship].[Geo]");
            assertThat(ship.getHierarchies().get(0).getLevels()).extracting(l -> l.getName())
                    .containsExactly("(All)", "Country", "State", "City");
            Dimension measures = sales.getDimensions().stream()
                    .filter(d -> d.getName().equals("Measures")).findFirst().orElseThrow();
            assertThat(measures.getHierarchies().get(0).getUniqueName()).isEqualTo("[Measures]");
        }
    }

    /** [Measures].Members lists the stored measures Amount and Quantity in order; the hidden Secret and the
     * calculated Price are not in it. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theStoredMeasuresInOrder(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT [Measures].Members ON 0 FROM [Sales]"), 0))
                .containsExactly("Amount", "Quantity");
    }

    /** A query without axes sums every fact row, also one whose geo key is missing from the table: 30+80+1000 =
     * 1110. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void noAxesSumsEveryFact(Art art) throws Exception {
        assertThat(SmallWorld.number(ask(art, "SELECT FROM [Sales]"))).isEqualTo(1110.0);
    }
}
