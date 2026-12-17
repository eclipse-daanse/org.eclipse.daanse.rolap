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
package org.eclipse.daanse.rolap.itests.worlds.sort;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.HideMember;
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
 * Cities ordered by the key of their state: Esch has no state, its state being hidden, so the ancestor is the null
 * member; the query runs and Esch, with the null key, stands first ascending, before the cities of Thuringia.
 */
@NoQuestion("checks an order by the key of a hidden ancestor")
class OrderedByTheKeyOfAHiddenAncestorTest {

    /**
     * Thuringia has Erfurt, Jena and Weimar; Berlin's only city is named like its state and hidden; Luxembourg's only
     * state is named like its country and hidden, with the city Esch below it.
     */
    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Erfurt
            2,Germany,Thuringia,Jena
            3,Germany,Thuringia,Weimar
            4,Germany,Berlin,Berlin
            5,Luxembourg,Luxembourg,Esch
            """;

    static final String SALES = """
            geo_id,amount
            1,40
            2,30
            3,5
            4,50
            5,7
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
                .dimension("Geo", d -> d.hierarchy(h -> h.allMember("All Geo").ragged()
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state"))
                                .hideMemberIf(HideMember.IF_PARENTS_NAME))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .hideMemberIf(HideMember.IF_PARENTS_NAME))))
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

    /** Cities ordered by the key of their state: Esch, whose state is hidden so its ancestor is the null member,
     * has the null key and stands first ascending: Esch, Erfurt, Jena, Weimar. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theNullKeyFirst(Art art) throws Exception {
        assertThat(SmallWorld.names(ask(art, "SELECT {[Measures].[Amount]} ON 0, Order([Geo].[Geo].[City].Members,"
                + " Ancestor([Geo].[Geo].CurrentMember, [Geo].[Geo].[State]).OrderKey, BASC) ON 1 FROM [Sales]"), 1))
                .containsExactly("Esch", "Erfurt", "Jena", "Weimar");
    }
}
