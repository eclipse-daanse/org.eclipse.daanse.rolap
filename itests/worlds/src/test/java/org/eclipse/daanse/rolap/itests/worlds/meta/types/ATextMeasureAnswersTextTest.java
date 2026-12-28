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
package org.eclipse.daanse.rolap.itests.worlds.meta.types;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A measure declared as text answers text in every cell, at the all member too: Jena "fine", Thuringia "fine, late",
 * all places "fine, fine, late" -- never a number or an error.
 */
@NoQuestion("checks the types of the metadata")
class ATextMeasureAnswersTextTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Thuringia,Weimar
            4,Germany,Bavaria,Munich
            """;

    /** Jena noted "fine", Erfurt "late", Munich "fine". */
    static final String SALES = """
            geo_id,amount,note
            1,30,fine
            2,40,late
            4,80,fine
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING))
                .table("sales", t -> t.column("geo_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("note", ValueKind.STRING)))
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
                .measure("Notes", m -> m.kind(ValueKind.STRING).column(sales.columnNamed("note"))
                        .aggregator(new AggregatorDef.TextAgg(false, ", ", null, null,
                                List.of(OrderedColumnDef.ascending(sales.columnNamed("note")))))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** A text measure joins the notes of its rows in order with ", " at every level: Jena "fine", Thuringia "fine,
     * late", the whole "fine, fine, late". */
    @ParameterizedTest
    @EnumSource(Art.class)
    void textEverywhere(Art art) throws Exception {
        Result result = ask(art, "SELECT {[Measures].[Notes]} ON 0, {[Geo].[Geo].[Germany].[Thuringia].[Jena],"
                + " [Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[All Geo]} ON 1 FROM [Sales]");
        assertThat(SmallWorld.value(result, 0, 0)).isInstanceOf(String.class).isEqualTo("fine");
        assertThat(SmallWorld.value(result, 0, 1)).isInstanceOf(String.class).isEqualTo("fine, late");
        assertThat(SmallWorld.value(result, 0, 2)).isInstanceOf(String.class).isEqualTo("fine, fine, late");
    }
}
