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
package org.eclipse.daanse.rolap.itests.worlds.query.formulas;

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
 * A calculated member made with WITH MEMBER hangs under its last existing parent: right under the hierarchy it is on
 * level 0 with neither parent nor children, under the All member it is on level 1 with All as its parent and the three
 * countries as its siblings.
 */
@NoQuestion("checks where a calculated place hangs")
class ACalculatedMemberHangsUnderItsLastParentTest {

    static final String GEO = """
            geo_id,country,state,city,plate
            1,Germany,Thuringia,Jena,J
            2,Germany,Thuringia,Erfurt,EF
            3,Germany,Thuringia,Weimar,WE
            4,Germany,Bavaria,Munich,M
            5,France,Ile-de-France,Paris,NULL
            6,USA,California,Los Angeles,NULL
            """;

    /** Jena 30, Erfurt 40, Weimar 5, Munich 80, Los Angeles 160; Paris nothing. */
    static final String SALES = """
            geo_id,amount
            1,30
            2,40
            3,5
            4,80
            6,160
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("geo", t -> t.column("geo_id", ValueKind.INTEGER).column("country", ValueKind.STRING)
                        .column("state", ValueKind.STRING).column("city", ValueKind.STRING)
                        .column("plate", ValueKind.STRING))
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
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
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

    /** Directly under the hierarchy a calculated member is on level 0 with neither parent nor children;
     * under the All member it is on level 1 with All Geo as parent and the three countries as siblings. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void topAndExtra(Art art) throws Exception {
        Result result = ask(art, "WITH MEMBER [Geo].[Geo].[Top] AS 1 MEMBER [Geo].[Geo].[All Geo].[Extra] AS 2"
                + " MEMBER [Measures].[TopLevel] AS [Geo].[Geo].[Top].Level.Ordinal"
                + " MEMBER [Measures].[TopHasNoParent] AS [Geo].[Geo].[Top].Parent IS NULL"
                + " MEMBER [Measures].[TopChildren] AS Count([Geo].[Geo].[Top].Children)"
                + " MEMBER [Measures].[ExtraLevel] AS [Geo].[Geo].[Extra].Level.Ordinal"
                + " MEMBER [Measures].[ExtraParent] AS [Geo].[Geo].[Extra].Parent.Name"
                + " MEMBER [Measures].[ExtraSiblings] AS Count([Geo].[Geo].[Extra].Siblings)"
                + " SELECT {[Measures].[TopLevel], [Measures].[TopHasNoParent], [Measures].[TopChildren],"
                + " [Measures].[ExtraLevel], [Measures].[ExtraParent], [Measures].[ExtraSiblings]} ON 0 FROM [Sales]");
        assertThat(SmallWorld.number(result, 0)).isEqualTo(0.0);
        assertThat(SmallWorld.value(result, 1)).isEqualTo(true);
        assertThat(SmallWorld.number(result, 2)).isEqualTo(0.0);
        assertThat(SmallWorld.number(result, 3)).isEqualTo(1.0);
        assertThat(SmallWorld.value(result, 4)).isEqualTo("All Geo");
        assertThat(SmallWorld.number(result, 5)).isEqualTo(3.0);
    }
}
