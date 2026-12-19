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
package org.eclipse.daanse.rolap.itests.worlds.elements;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Member;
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
 * A level whose names are not unique counts its members as pairs with the next unique level above: Neustadt under
 * Thuringia and Neustadt under Bavaria are two of the seven cities, though there are six names; the All level has 1.
 */
@NoQuestion("checks the elements of a bound catalog")
class ALevelNotUniqueCountsItsPairsTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Neustadt
            4,Germany,Bavaria,Munich
            5,Germany,Bavaria,Neustadt
            6,France,Ile-de-France,Paris
            7,USA,California,Los Angeles
            """;

    /** Jena 30, Neustadt in Thuringia 10, Neustadt in Bavaria 20. */
    static final String SALES = """
            geo_id,amount
            1,30
            3,10
            5,20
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
                        .level("Country", l -> l.uniqueMembers().column(geo.columnNamed("country")))
                        .level("State", l -> l.uniqueMembers().column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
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


    /** The first member of the first position of the axis the query puts on columns. */
    private static Member first(SmallWorld.Opened open, String set) {
        return open.execute("SELECT " + set + " ON 0 FROM [Sales]").getAxes()[0].getPositions().get(0).get(0);
    }

    /**
     * A level with non-unique names counts its members as pairs with the unique level above: the cities are 7
     * though Neustadt (in Thuringia and in Bavaria) is one name, and the All level has 1.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theCardinalityCountsThePairs(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            CatalogReader reader = open.connection().getCatalogReader();
            Member city = first(open, "[Geo].[Geo].[City].Members");
            Member all = first(open, "{[Geo].[Geo].[All Geo]}");
            assertThat(reader.getLevelCardinality(city.getLevel(), false, true)).isEqualTo(7);
            assertThat(reader.getLevelCardinality(all.getLevel(), false, true)).isEqualTo(1);
            assertThat(SmallWorld.number(open.execute(
                    "WITH MEMBER [Measures].[N] AS Count([Geo].[Geo].[City].Members) SELECT {[Measures].[N]} ON 0"
                            + " FROM [Sales]"), 0)).isEqualTo(7.0);
        }
    }
}
