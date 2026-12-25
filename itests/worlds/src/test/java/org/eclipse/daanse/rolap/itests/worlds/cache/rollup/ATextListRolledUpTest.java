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
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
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
 * A text measure that lists its items with a separator: Thuringia lists a,a,b,b,c and, distinct, the kinds a, b and
 * c -- the same after its cities were asked, as from the facts. (The distinct list names no order: a DISTINCT beside
 * an ORDER BY is dropped by both arts, also of the listed column itself, where SQL could keep it.)
 */
@NoQuestion("checks a value rolled up from cached cells")
class ATextListRolledUpTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena sold a and b, Erfurt b and c, Weimar a. */
    static final String SALES = """
            geo_id,item,amount
            1,a,1
            1,b,1
            2,b,1
            2,c,1
            3,a,1
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("item", ValueKind.STRING)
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
                .measure("Items", m -> m.kind(ValueKind.STRING).aggregator(new AggregatorDef.TextAgg(false, ",", null,
                        null, List.of(new OrderedColumnDef(sales.columnNamed("item"), OrderedColumnDef.Direction.ASC))))
                        .column(sales.columnNamed("item")))
                .measure("Kinds", m -> m.kind(ValueKind.STRING)
                        .aggregator(new AggregatorDef.TextAgg(true, ",", null, null, List.of()))
                        .column(sales.columnNamed("item"))))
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


    private static List<Object> thuringia(Art art, boolean citiesFirst) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String measures = "{[Measures].[Items], [Measures].[Kinds]}";
            if (citiesFirst) {
                open.execute("SELECT " + measures + " ON 0, [Geo].[Geo].[Germany].[Thuringia].Children ON 1"
                        + " FROM [Sales]");
            }
            Result result = open.execute("SELECT " + measures + " ON 0 FROM [Sales]"
                    + " WHERE [Geo].[Geo].[Germany].[Thuringia]");
            return List.of(SmallWorld.value(result, 0), SmallWorld.value(result, 1));
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void asFromTheFacts(Art art) throws Exception {
        for (boolean citiesFirst : new boolean[] { false, true }) {
            List<Object> lists = thuringia(art, citiesFirst);
            assertThat(lists.get(0)).isEqualTo("a,a,b,b,c");
            assertThat(String.valueOf(lists.get(1)).split(",")).containsExactlyInAnyOrder("a", "b", "c");
        }
    }
}
