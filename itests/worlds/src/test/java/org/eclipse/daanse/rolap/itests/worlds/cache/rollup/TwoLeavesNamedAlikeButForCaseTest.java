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
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A hierarchy without All whose levels key their members apart from their names; two leaves are named a and A. NON
 * EMPTY across the cities with two measures shows each leaf with its own cells: a 10 and 1, A 20 and 2, b 30 and 3.
 */
class TwoLeavesNamedAlikeButForCaseTest {

    static final String LEAF = """
            leaf_id,grp_key,grp_name,leaf_key,leaf_name
            1,g1,Group,1,a
            2,g1,Group,2,A
            3,g1,Group,3,b
            """;

    /** a in Jena 10 and 1, A in Jena 20 and 2, b in Erfurt 30 and 3. */
    static final String SALES = """
            leaf_id,geo_id,amount,quantity
            1,1,10,1
            2,1,20,2
            3,2,30,3
            """;

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("leaf", t -> t.column("leaf_id", ValueKind.INTEGER).column("grp_key", ValueKind.STRING)
                        .column("grp_name", ValueKind.STRING).column("leaf_key", ValueKind.INTEGER)
                        .column("leaf_name", ValueKind.STRING))
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
                .table("sales", t -> t.column("leaf_id", ValueKind.INTEGER).column("geo_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER).column("quantity", ValueKind.INTEGER)))
                .csv("leaf", LEAF).csv("sales", SALES)
                .csv("geo", GEO);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef leaf = world.table("leaf");
        TableDef sales = world.table("sales");
        TableDef geo = world.table("geo");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Leaf", d -> d.hierarchy(h -> h.noAllMember()
                        .rows(RelationalSource.Table.of(leaf), leaf.columnNamed("leaf_id"))
                        .level("Group", l -> l.columns(new LevelColumns(List.of(leaf.columnNamed("grp_key")),
                                leaf.columnNamed("grp_name"), null, null, List.of(), null)))
                        .level("Leaf", l -> l.columns(new LevelColumns(List.of(leaf.columnNamed("leaf_key")),
                                leaf.columnNamed("leaf_name"), null, null, List.of(), null)))))
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Leaf", UsageJoin.by(sales.columnNamed("leaf_id")))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Quantity", m -> m.column(sales.columnNamed("quantity"))))
                .build();
    }

    private static Result ask(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result ask(SmallWorld world, Art art, Ask query) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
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


    /**
     * Two leaves named a and A stay apart under NON EMPTY: a in Jena has 10 and 1, A in Jena 20 and 2, and b in
     * Erfurt 30 (and 3).
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void eachLeafItsOwnCells(Art art) throws Exception {
        String shortQuestion = "Amount and Quantity by leaf and city, where there are sales";
        String longQuestion = """
                Show the Amount and the Quantity of every combination of every leaf with every city that has an Amount
                or a Quantity.
                """;
        String typedQuestion = "amount and quantity per leaf and city, no empties";
        String mdx = """
                SELECT {[Measures].[Amount], [Measures].[Quantity]} ON COLUMNS,
                       NON EMPTY CrossJoin([Leaf].[Leaf].[Leaf].Members, [Geo].[Geo].[City].Members) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(world(), art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.tuples(result, 1)).containsExactly(List.of("a", "Jena"), List.of("A", "Jena"),
                List.of("b", "Erfurt"));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(10.0);
        assertThat(SmallWorld.number(result, 1, 0)).isEqualTo(1.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(20.0);
        assertThat(SmallWorld.number(result, 1, 1)).isEqualTo(2.0);
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(30.0);
    }
}
