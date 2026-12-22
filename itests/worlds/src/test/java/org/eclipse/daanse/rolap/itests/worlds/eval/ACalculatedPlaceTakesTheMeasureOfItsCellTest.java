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
package org.eclipse.daanse.rolap.itests.worlds.eval;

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
 * A calculated member of a place on an axis works with the measure of each cell: Jena and Munich together sold 7 for
 * 110. A total row summing the All member holds everything, 150 for 9.
 */
class ACalculatedPlaceTakesTheMeasureOfItsCellTest {

    static final String GEO = """
            geo_id,country,state,city
            1,Germany,Thuringia,Jena
            2,Germany,Thuringia,Erfurt
            3,Germany,Bavaria,Munich
            """;

    /** Jena sold 3 for 30, Erfurt 2 for 40, Munich 4 for 80. */
    static final String SALES = """
            geo_id,amount,quantity
            1,30,3
            2,40,2
            3,80,4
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

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A calculated place works with the measure of each cell: Jena plus Munich gives Amount 110 and
     * Quantity 7, and the sum over the All member gives 150 and 9. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void perCellMeasure(Art art) throws Exception {
        String shortQuestion = "Amount and quantity of Jena plus Munich, and of the total";
        String longQuestion = """
                Define a place named Two: Jena plus Munich, and a place named Total: the sum over the total of the
                geography. Show the Amount and the Quantity of Two and of Total.
                """;
        String typedQuestion = "amount, quantity: jena+munich vs grand total";
        String mdx = """
                WITH
                    MEMBER [Geo].[Geo].[Two] AS
                        [Geo].[Geo].[Germany].[Thuringia].[Jena] + [Geo].[Geo].[Germany].[Bavaria].[Munich]
                    MEMBER [Geo].[Geo].[Total] AS
                        Sum({[Geo].[Geo].[All Geo]})
                SELECT {[Measures].[Amount], [Measures].[Quantity]} ON COLUMNS,
                       {[Geo].[Geo].[Two], [Geo].[Geo].[Total]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(110.0);
        assertThat(SmallWorld.number(result, 1, 0)).isEqualTo(7.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(150.0);
        assertThat(SmallWorld.number(result, 1, 1)).isEqualTo(9.0);
    }
}
