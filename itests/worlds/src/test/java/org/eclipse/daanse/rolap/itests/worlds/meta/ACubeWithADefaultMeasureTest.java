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

/**
 * A cube that names a default measure reads it where a query names none: the quantity, 3 at Jena and 10 over all,
 * also under NON EMPTY with a filter by another measure -- Erfurt and Munich above an amount of 30, with 1 and 4.
 */
@NoQuestion("checks the metadata of the catalog")
class ACubeWithADefaultMeasureTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena sold 30 in 3 pieces, Erfurt 40 in 1, Weimar 5 in 2, Munich 80 in 4. */
    static final String SALES = """
            geo_id,amount,quantity
            1,30,3
            2,40,1
            3,5,2
            4,80,4
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("quantity", ValueKind.INTEGER)))
                .csv("geo", GEO).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef geo = world.table("geo");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .defaultMeasure("Quantity")
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Quantity", m -> m.column(sales.columnNamed("quantity"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A cube with the default measure Quantity answers a query that names no measure with it: Jena 3, the total
     * 3+1+2+4 = 10, and a filter on Amount > 30 keeps Munich (4 pieces) and Erfurt (1 piece). */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theQuantityWithoutAMeasure(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Geo].[Geo].[Germany].[Thuringia].[Jena], [Geo].[Geo].[All Geo]} ON"
                + " 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(3.0);
        assertThat(SmallWorld.number(result, 1)).isEqualTo(10.0);
        Result filtered = ask(art, "SELECT NON EMPTY Filter([Geo].[Geo].[City].Members, [Measures].[Amount] > 30) ON 0"
                + " FROM [Sales]");
        assertThat(SmallWorld.names(filtered, 0)).containsExactly("Munich", "Erfurt");
        assertThat(SmallWorld.number(filtered, 0)).isEqualTo(4.0);
        assertThat(SmallWorld.number(filtered, 1)).isEqualTo(1.0);
    }
}
