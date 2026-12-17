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
package org.eclipse.daanse.rolap.itests.worlds.fun.visualtotals;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * VisualTotals with a pattern names the total by the pattern and keeps the member's name: Thuringia shown with Jena
 * and Erfurt is captioned "Shown Thuringia" and still named Thuringia.
 */
class VisualTotalsWithACaptionPatternTest {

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
                .description("Sales, one record per sale, by place from country down to city.")
                .dimension("Geo", d -> d
                        .description("Where the sale happened, from country through state down to city.")
                        .hierarchy(h -> h.allMember("All Geo")
                        .rows(RelationalSource.Table.of(geo), geo.columnNamed("geo_id"))
                        .level("Country", l -> l.column(geo.columnNamed("country")))
                        .level("State", l -> l.column(geo.columnNamed("state")))
                        .level("City", l -> l.column(geo.columnNamed("city"))
                                .property("Plate", ValueKind.STRING, geo.columnNamed("plate")))))
                .facts(RelationalSource.Table.of(sales))
                .join("Geo", UsageJoin.by(sales.columnNamed("geo_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** VisualTotals with the pattern "Shown *" captions Thuringia "Shown Thuringia" and keeps its name Thuringia;
     * its value is 70. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void captionByPatternNameKept(Art art) throws Exception {
        String shortQuestion = "Thuringia as the total of Jena and Erfurt, captioned Shown";
        String longQuestion = """
                Make a list named Shown of Thuringia, Jena and Erfurt, each place as the total of the places inside it
                that are shown after it, the totals captioned "Shown" before the name. Show the Amount of Shown.
                """;
        String typedQuestion = "thuringia total of jena erfurt, label it Shown";
        String mdx = """
                WITH
                    SET [Shown] AS
                        VisualTotals({[Geo].[Geo].[Germany].[Thuringia], [Geo].[Geo].[Germany].[Thuringia].[Jena],
                                      [Geo].[Geo].[Germany].[Thuringia].[Erfurt]},
                                     "Shown *")
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       [Shown] ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        var thuringia = result.getAxes()[1].getPositions().get(0).get(0);
        assertThat(thuringia.getName()).isEqualTo("Thuringia");
        assertThat(thuringia.getCaption()).isEqualTo("Shown Thuringia");
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(70.0);
    }
}
