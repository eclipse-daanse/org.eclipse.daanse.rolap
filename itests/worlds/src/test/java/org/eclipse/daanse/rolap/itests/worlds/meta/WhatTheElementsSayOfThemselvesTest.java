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
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.NamedSet;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Cube;
import java.util.HashMap;
import java.util.Map;

/**
 * The elements of a catalog tell what it says of them: catalog, cube, the shared dimension in each use, its hierarchy
 * and level, a measure, a calculated member and a named set carry their description and annotations; members read from
 * the data carry none. On an axis a member and its level carry the hierarchy [Ship].[Geo] of their use, the measures
 * [Measures]; a calculated member under the use Ship carries Ship in its unique name and sums over Ship (Thuringia
 * shipped 50). The same use over two connections is equal, with equal hashes; Ship and Bill are not, nor Geo of Staff.
 */
@NoQuestion("checks the metadata of the catalog")
class WhatTheElementsSayOfThemselvesTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Shipped from Jena billed to Munich 10, shipped from Munich billed to Munich 20, from Erfurt to Jena 40. */
    static final String SALES = """
            ship_geo,bill_geo,amount
            1,3,10
            3,3,20
            2,1,40
            """;

    /** Jena has a staff of 5, Munich of 12. */
    static final String STAFF = """
            geo_id,headcount
            1,5
            3,12
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("ship_geo", ValueKind.INTEGER).column("bill_geo", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER))
                .table("staff", t -> t.column("geo_id", ValueKind.INTEGER).column("headcount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES).csv("staff", STAFF);
    }

    /** The shared Geo is Ship and Bill in Sales and Geo in Staff; every element carries a description and a note. */
    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").description("The shop").meta("owner", "Jena").schema(world.schema())
                .dimension("Geo", d -> d.description("Where").meta("kind", "place").hierarchy(h -> h
                        .description("Country to city").meta("depth", "3").allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")).description("A town")
                                .meta("smallest", "yes"))))
                .cube("Sales", c -> c.description("What was sold").meta("unit", "EUR")
                        .dimension("Ship", "Geo").dimension("Bill", "Geo")
                        .facts(RelationalSource.Table.of(sales))
                        .join("Ship", UsageJoin.by(sales.columnNamed("ship_geo")))
                        .join("Bill", UsageJoin.by(sales.columnNamed("bill_geo")))
                        .measure("Amount", m -> m.column(sales.columnNamed("amount")).description("Money in")
                                .meta("sign", "+"))
                        .calculatedMember("Double", "[Measures].[Amount] * 2", m -> m.description("Twice")
                                .meta("factor", "2"))
                        .namedSet("Thuringian", "{[Ship].[Geo].[Germany].[Thuringia]}", s -> s.description("A state")
                                .meta("size", "1")))
                .cube("Staff", c -> c.dimension("Geo").facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .measure("Headcount", m -> m.column(staff.columnNamed("headcount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Cube cube(SmallWorld.Opened open, String name) {
        return open.connection().getCatalog().getCubes().stream().filter(c -> c.getName().equals(name)).findFirst()
                .orElseThrow();
    }

    private static Dimension dimension(
            Cube cube, String name) {
        return cube.getDimensions().stream().filter(d -> d.getName().equals(name)).findFirst().orElseThrow();
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void descriptionsAndAnnotations(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Catalog catalog = open.connection().getCatalog();
            assertThat(catalog.getMetaData().get("owner")).isEqualTo("Jena");
            Cube sales = cube(open, "Sales");
            assertThat(sales.getDescription()).isEqualTo("What was sold");
            assertThat(sales.getMetaData().get("unit")).isEqualTo("EUR");
            for (String use : new String[] {"Ship", "Bill"}) {
                Dimension dimension = dimension(sales, use);
                assertThat(dimension.getDescription()).as(use).isEqualTo("Where");
                assertThat(dimension.getMetaData().get("kind")).as(use).isEqualTo("place");
                Hierarchy hierarchy = dimension.getHierarchies().get(0);
                assertThat(hierarchy.getDescription()).as(use).isEqualTo("Country to city");
                assertThat(hierarchy.getMetaData().get("depth")).as(use).isEqualTo("3");
                Level city = hierarchy.getLevels().get(3);
                assertThat(city.getDescription()).as(use).isEqualTo("A town");
                assertThat(city.getMetaData().get("smallest")).as(use).isEqualTo("yes");
            }
            Map<String, Member> measures = new HashMap<>();
            sales.getMeasures().forEach(m -> measures.put(m.getName(), m));
            assertThat(measures.get("Amount").getDescription()).isEqualTo("Money in");
            assertThat(measures.get("Amount").getMetaData().get("sign")).isEqualTo("+");
            NamedSet set = sales.getNamedSets()[0];
            assertThat(set.getDescription()).isEqualTo("A state");
            assertThat(set.getMetaData().get("size")).isEqualTo("1");
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void aCalculatedMemberCarriesItsOwn(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Double]} ON 0, {[Ship].[Geo].[Germany].[Thuringia].[Jena]} ON 1"
                + " FROM [Sales]");
        Member doubled = result.getAxes()[0].getPositions().get(0).get(0);
        assertThat(doubled.getDescription()).isEqualTo("Twice");
        assertThat(doubled.getMetaData().get("factor")).isEqualTo("2");
        Member jena = result.getAxes()[1].getPositions().get(0).get(0);
        assertThat(jena.getDescription()).isNullOrEmpty();
        assertThat(jena.getMetaData() == null || jena.getMetaData().size() == 0).isTrue();
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theHierarchiesOnAnAxis(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Ship].[Geo].[Germany].[Inland] AS"
                + " Aggregate({[Ship].[Geo].[Germany].[Thuringia]})"
                + " SELECT {[Measures].[Amount]} ON 0, {[Ship].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Ship].[Geo].[Germany].[Inland]} ON 1 FROM [Sales]");
        Member jena = result.getAxes()[1].getPositions().get(0).get(0);
        assertThat(jena.getHierarchy().getUniqueName()).isEqualTo("[Ship].[Geo]");
        assertThat(jena.getLevel().getHierarchy().getUniqueName()).isEqualTo("[Ship].[Geo]");
        assertThat(result.getAxes()[0].getPositions().get(0).get(0).getHierarchy().getUniqueName())
                .isEqualTo("[Measures]");
        Member inland = result.getAxes()[1].getPositions().get(1).get(0);
        assertThat(inland.getUniqueName()).isEqualTo("[Ship].[Geo].[Germany].[Inland]");
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(50.0);
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void equalAcrossConnections(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            Dimension ship = dimension(cube(open, "Sales"), "Ship");
            Dimension again = dimension(cube(open, "Sales"), "Ship");
            assertThat(again).isEqualTo(ship).hasSameHashCodeAs(ship);
            assertThat(dimension(cube(open, "Sales"), "Bill")).isNotEqualTo(ship);
            assertThat(dimension(cube(open, "Staff"), "Geo")).isNotEqualTo(ship);
        }
    }
}
