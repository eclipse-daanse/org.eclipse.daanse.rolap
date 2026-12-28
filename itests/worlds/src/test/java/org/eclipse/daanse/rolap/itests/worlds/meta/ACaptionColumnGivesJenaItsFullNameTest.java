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

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A level with a caption column shows each member by that column and keeps its name: Jena is named Jena and shown as
 * "Jena (Saale)", the town on the river.
 */
@NoQuestion("checks the metadata of the catalog")
class ACaptionColumnGivesJenaItsFullNameTest {

    static final String GEO = """
            geo_id,country,state,city,full_name
            1,Germany,Thuringia,Jena,Jena (Saale)
            2,Germany,Thuringia,Erfurt,Erfurt
            """;

    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("full_name", ValueKind.STRING))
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
                        .level("City", l -> l.columns(new LevelColumns(List.of(geo.columnNamed("city")),
                                geo.columnNamed("city"), geo.columnNamed("full_name"), null, List.of(), null)))))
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

    /** A level's caption column changes only the caption: Jena keeps the name "Jena" but shows "Jena (Saale)". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void nameAndCaptionOfJena(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Measures].[Name] AS [Geo].[Geo].CurrentMember.Name"
                + " MEMBER [Measures].[Caption] AS [Geo].[Geo].CurrentMember.Caption"
                + " SELECT {[Measures].[Name], [Measures].[Caption]} ON 0 FROM [Sales] WHERE"
                + " [Geo].[Geo].[Germany].[Thuringia].[Jena]");
        assertThat(SmallWorld.value(result, 0)).isEqualTo("Jena");
        assertThat(SmallWorld.value(result, 1)).isEqualTo("Jena (Saale)");
    }
}
