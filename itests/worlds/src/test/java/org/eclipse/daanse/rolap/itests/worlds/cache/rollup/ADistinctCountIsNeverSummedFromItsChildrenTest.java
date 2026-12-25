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
package org.eclipse.daanse.rolap.itests.worlds.cache.rollup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A distinct count and an average are never rolled up from their children: Thuringia has 2 customers (Jena and
 * Erfurt both sold to customer 1) and an average of 26.25 over its four sales, also when its cities were asked before.
 */
@NoQuestion("checks a value rolled up from cached cells")
class ADistinctCountIsNeverSummedFromItsChildrenTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 10 and 50 to customer 1, Erfurt 40 to customer 1, Weimar 5 to customer 2, Munich 80 to customer 3. */
    static final String SALES = """
            geo_id,customer,amount
            1,1,10
            1,1,50
            2,1,40
            3,2,5
            4,3,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("customer", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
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
                .measure("Customers", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("customer")))
                .measure("Average", m -> m.aggregator(AggregatorDef.Standard.AVG).column(sales.columnNamed("amount"))))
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


    private static List<Double> thuringia(Art art, boolean citiesFirst) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String measures = "{[Measures].[Amount], [Measures].[Customers], [Measures].[Average]}";
            if (citiesFirst) {
                open.execute("SELECT " + measures + " ON 0, [Geo].[Geo].[Germany].[Thuringia].Children ON 1"
                        + " FROM [Sales]");
            }
            Result result = open.execute("SELECT " + measures + " ON 0 FROM [Sales]"
                    + " WHERE [Geo].[Geo].[Germany].[Thuringia]");
            return List.of(SmallWorld.number(result, 0), SmallWorld.number(result, 1),
                    SmallWorld.number(result, 2));
        }
    }

    /**
     * Thuringia has 2 distinct customers, not the sum of its cities' counts, and an average of 26.25 (105 over 4
     * sales), also when its cities were asked before.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void notSummed(Art art) throws Exception {
        assertThat(thuringia(art, false)).containsExactly(105.0, 2.0, 26.25);
        assertThat(thuringia(art, true)).containsExactly(105.0, 2.0, 26.25);
    }
}
