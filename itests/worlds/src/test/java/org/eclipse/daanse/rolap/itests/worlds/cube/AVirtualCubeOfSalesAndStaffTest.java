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
package org.eclipse.daanse.rolap.itests.worlds.cube;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A virtual cube takes measures from its base cubes; each shows, per member of a shared dimension, what its own cube
 * holds: Jena sold 30 with a staff of 5, Erfurt 40 without staff, Munich 80 with 12.
 */
class AVirtualCubeOfSalesAndStaffTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena sold 30, Erfurt 40, Munich 80. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,80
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
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER))
                .table("staff", t -> t.column("geo_id", ValueKind.INTEGER).column("headcount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES).csv("staff", STAFF);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        TableDef staff = world.table("staff");
        return Olap.catalog("Shop").schema(world.schema())
                .dimension("Geo", d -> d.description("Where the shop stands, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .cube("Sales", c -> c.description("Sales of the shops, one record per sale, by place.")
                        .dimension("Geo").facts(RelationalSource.Table.of(sales))
                        .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                        .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                                .column(sales.columnNamed("amount"))))
                .cube("Staff", c -> c.description("Staff of the shops, one record per place, by place.")
                        .dimension("Geo").facts(RelationalSource.Table.of(staff))
                        .join("Geo", UsageJoin.by(staff.columnNamed("geo_id")))
                        .measure("Headcount", m -> m.description("Number of people on the staff, summed.")
                                .column(staff.columnNamed("headcount"))))
                .virtualCube("Shop", v -> v.description("Sales and staff of the shops together, by place.")
                        .cube("Sales").cube("Staff").dimension("Geo")
                        .measure("Sales", "Amount").measure("Staff", "Headcount"))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Per city each virtual-cube measure shows what its own cube holds: Munich 12 staff, Erfurt no staff
     * (empty), Jena 30 sold with a staff of 5.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachMeasureFromItsCube(Art art) throws Exception {
        String shortQuestion = "Amount and headcount of every city in the cube Shop";
        String longQuestion = """
                Show the Amount and the Headcount of every city, in the cube Shop.
                """;
        String typedQuestion = "shop: amount + headcount per city";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Headcount]} ON COLUMNS,
                       [Geo].[Geo].[City].Members ON ROWS
                FROM [Shop]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Munich", "Erfurt", "Jena");
        assertThat(SmallWorld.number(result, 1, 0)).isEqualTo(12.0);
        assertThat(SmallWorld.number(result, 1, 1)).as("Erfurt has no staff").isNull();
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(30.0);
        assertThat(SmallWorld.number(result, 1, 2)).isEqualTo(5.0);
    }

    /** For Germany the virtual cube shows the Amount 30 + 40 + 80 = 150 and the Headcount 5 + 12 = 17. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void germanyHoldsBoth(Art art) throws Exception {
        String shortQuestion = "Amount and headcount of Germany in the cube Shop";
        String longQuestion = """
                For Germany, show the Amount and the Headcount, in the cube Shop.
                """;
        String typedQuestion = "germany amount and headcount from shop";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Headcount]} ON COLUMNS
                FROM [Shop]
                WHERE [Geo].[Geo].[Germany]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0)).isEqualTo(150.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(17.0);
    }
}
