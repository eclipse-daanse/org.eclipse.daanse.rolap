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

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.ParentChildColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A distinct count at a boss counts the customers of the whole team once: Anna's team sold to Xaver, Yvonne and Zoe,
 * three -- not the four of Anna's own count and her children's --, Ben's to Xaver and Zoe; the amount per customer
 * is worked out over the same team, 150 / 3.
 */
class CustomersOfABossesTeamTest {

    /** A shop in Jena: Anna runs it, Ben and Clara work for her, David for Ben. */
    static final String STAFF = """
            employee_id,name,boss_id
            1,Anna,NULL
            2,Ben,1
            3,Clara,1
            4,David,2
            """;

    /** Anna sold 10, Ben 20, Clara 40, David 80 -- to Xaver, Xaver, Yvonne and Zoe. */
    static final String SALES = """
            employee_id,amount,customer
            1,10,Xaver
            2,20,Xaver
            3,40,Yvonne
            4,80,Zoe
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("staff", t -> t.column("employee_id", ValueKind.INTEGER).column("name", ValueKind.STRING)
                        .column("boss_id", ValueKind.INTEGER))
                .table("sales", t -> t.column("employee_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)
                        .column("customer", ValueKind.STRING)))
                .csv("staff", STAFF).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef staff = world.table("staff");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Staff", d -> d.hierarchy(h -> h.allMember("All Staff").parentChild()
                        .rows(RelationalSource.Table.of(staff), staff.columnNamed("employee_id"))
                        .parentColumns(new ParentChildColumns(staff.columnNamed("boss_id"), null, null))
                        .level("Employee", l -> l.columns(new LevelColumns(List.of(staff.columnNamed("employee_id")),
                                staff.columnNamed("name"), null, null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Staff", UsageJoin.by(sales.columnNamed("employee_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount")))
                .measure("Customers", m -> m.aggregator(AggregatorDef.Standard.DISTINCT_COUNT)
                        .column(sales.columnNamed("customer")))
                .calculatedMember("Per Customer", "[Measures].[Amount] / [Measures].[Customers]"))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** A distinct count at a boss counts the whole team's customers once: Anna's team has 3 (Xaver, Yvonne,
     * Zoe), the Per Customer is 150 / 3 = 50, and Ben's team has 2.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void annaAndBen(Art art) throws Exception {
        String shortQuestion = "Customers and Per Customer of Anna and of Ben";
        String longQuestion = """
                Show the Customers and the Per Customer of Anna and of Ben.
                """;
        String typedQuestion = "customers and per customer anna ben";
        String mdx = """
                SELECT {[Measures].[Customers], [Measures].[Per Customer]} ON COLUMNS,
                       {[Staff].[Staff].[Anna], [Staff].[Staff].[Anna].[Ben]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(3.0);
        assertThat(SmallWorld.number(result, 1, 0)).isEqualTo(50.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(2.0);
    }
}
