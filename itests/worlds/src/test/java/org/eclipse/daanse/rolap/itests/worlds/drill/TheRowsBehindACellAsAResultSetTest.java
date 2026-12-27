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
package org.eclipse.daanse.rolap.itests.worlds.drill;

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
import java.util.ArrayList;
import java.sql.ResultSet;
import java.util.Optional;
import java.util.List;

/**
 * The rows behind a cell read as a JDBC result set: next runs to the end and then stays false, and a value is found by
 * its index or by its label in any case.
 *
 * <p>After close the arts part: the provider's rows answer next with false, ROLAP hands back its database's result set,
 * which refuses next on a closed statement as JDBC has it -- not pinned here.
 */
@NoQuestion("checks which cells drill through and to which rows")
class TheRowsBehindACellAsAResultSetTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            5,France,Ile-de-France,Paris
            6,USA,California,Los Angeles
            """;

    /** Jena 30 and 10, Erfurt 40. */
    static final String SALES = """
            geo_id,amount
            1,30
            1,10
            2,40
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
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /**
     * The rows behind Jena's cell read as a JDBC result set: next runs through the amounts 30 and 10, then stays
     * false, and a value is found by index or by its label in any case.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nextIndexAndLabel(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world));
                ResultSet rows = open.connection().createStatement().executeQuery(open.connection().parseStatement(
                        "DRILLTHROUGH SELECT {[Measures].[Amount]} ON 0 FROM [Sales] WHERE"
                                + " [Geo].[Geo].[Germany].[Thuringia].[Jena] RETURN [Measures].[Amount]"),
                        Optional.empty(), null)) {
            List<Double> amounts = new ArrayList<>();
            while (rows.next()) {
                assertThat(((Number) rows.getObject("AMOUNT")).doubleValue())
                        .isEqualTo(((Number) rows.getObject(1)).doubleValue());
                amounts.add(((Number) rows.getObject(1)).doubleValue());
            }
            assertThat(amounts).containsExactlyInAnyOrder(30.0, 10.0);
            assertThat(rows.next()).isFalse();
        }
    }
}
