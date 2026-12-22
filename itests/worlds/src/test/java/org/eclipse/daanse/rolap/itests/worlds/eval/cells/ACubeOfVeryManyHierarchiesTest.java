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
package org.eclipse.daanse.rolap.itests.worlds.eval.cells;

import static org.assertj.core.api.Assertions.assertThat;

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
 * A cube with very many hierarchies answers a query without axes with the total of its measure, at the edges of a
 * word of bits: 63, 64, 65, 128 and 129 dimensions, each over the same two cities.
 */
@NoQuestion("checks how cells are read")
class ACubeOfVeryManyHierarchiesTest {

    static final String GEO = """
            geo_id,city
            1,Jena
            2,Erfurt
            """;

    /** Jena 30, Erfurt 40. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    /** A cube with {@code n} dimensions, each over the cities. */
    private static CatalogDef shop(SmallWorld world, int n) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> {
            for (int i = 1; i <= n; i++) {
                c.dimension("D" + i, d -> d.hierarchy(h -> h.allMember("All")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("City", l -> l.column(geo.columnNamed("city")))));
                c.join("D" + i, UsageJoin.by(sales.columnNamed("geo_id")));
            }
            c.facts(RelationalSource.Table.of(sales)).measure("Amount", m -> m.column(sales.columnNamed("amount")));
        }).build();
    }

    /** With 63, 64, 65, 128 and 129 dimensions a query without axes gives the total 70, and 30 with the
     * last dimension at Jena. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void atTheEdgesOfAWord(Art art) throws Exception {
        for (int n : new int[] { 63, 64, 65, 128, 129 }) {
            SmallWorld world = world();
            try (SmallWorld.Opened open = world.open(art, shop(world, n))) {
                assertThat(SmallWorld.number(open.execute("SELECT FROM"
                        + " [Sales]"))).as(n + " dimensions").isEqualTo(70.0);
                assertThat(SmallWorld.number(open.execute("SELECT FROM [Sales] WHERE"
                        + " [D" + n + "].[D" + n + "].[Jena]")))
                        .as(n + " dimensions, the last at Jena").isEqualTo(30.0);
            }
        }
    }
}
