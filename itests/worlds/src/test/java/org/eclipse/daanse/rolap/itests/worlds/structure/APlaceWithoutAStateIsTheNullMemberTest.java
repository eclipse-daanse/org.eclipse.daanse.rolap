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
package org.eclipse.daanse.rolap.itests.worlds.structure;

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
 * Cube Sales with a Geo hierarchy of Country, State and City over three rows: Jena in Thuringia 30, Munich in Bavaria
 * 80 and Helgoland, which has no state, 9. The row with no state gets a member of its own at the State level, named
 * #null, that holds the facts of the row. The children of Germany are #null, Bavaria and Thuringia, with the #null
 * member before the named states, and #null reads 9.
 */
@NoQuestion("checks the structure a catalog binds to")
class APlaceWithoutAStateIsTheNullMemberTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Bavaria,Munich
            3,Germany,NULL,Helgoland
            """;

    /** Jena 30, Munich 80, Helgoland, an island of no state here, 9. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,80
            3,9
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

    /** A row without a state becomes the member #null, listed before Bavaria and Thuringia, with the facts of
     * that row: Helgoland's 9.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theNullStateOfGermany(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Amount]} ON 0, [Geo].[Geo].[Germany].Children ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("#null", "Bavaria", "Thuringia");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(9.0);
    }
}
