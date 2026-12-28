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
import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.LevelKind;
import org.eclipse.daanse.olap.metadata.model.ValueKind;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.LevelColumns;
import org.eclipse.daanse.olap.metadata.relational.ParentChildColumns;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.olap.testkit.world.Ask;
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A parent-child hierarchy: each employee names a boss, the one without is the root. A member's value is its own sales
 * and those of everyone below it -- Anna's shop 150, Ben's team 100 -- and a leaf is its own.
 */
class TheStaffOfAShopInJenaTest {

    /** A shop in Jena: Anna runs it, Ben and Clara work for her, David for Ben. */
    static final String STAFF = """
            employee_id,name,boss_id
            1,Anna,NULL
            2,Ben,1
            3,Clara,1
            4,David,2
            """;

    /** Anna sold 10, Ben 20, Clara 40, David 80. */
    static final String SALES = """
            employee_id,amount
            1,10
            2,20
            3,40
            4,80
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("staff", t -> t.column("employee_id", ValueKind.INTEGER).column("name", ValueKind.STRING)
                        .column("boss_id", ValueKind.INTEGER))
                .table("sales", t -> t.column("employee_id", ValueKind.INTEGER).column("amount", ValueKind.INTEGER)))
                .csv("staff", STAFF).csv("sales", SALES);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef staff = world.table("staff");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .description("Sales of a shop, one record per sale, by employee and boss.")
                .dimension("Staff", d -> d.description("The employees of the shop, arranged under their bosses.")
                        .hierarchy(h -> h.allMember("All Staff").parentChild()
                        .rows(RelationalSource.Table.of(staff), staff.columnNamed("employee_id"))
                        .parentColumns(new ParentChildColumns(staff.columnNamed("boss_id"), null, null))
                        .level("Employee", l -> l.columns(new LevelColumns(List.of(staff.columnNamed("employee_id")),
                                staff.columnNamed("name"), null, null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Staff", UsageJoin.by(sales.columnNamed("employee_id")))
                .measure("Amount", m -> m.description("Amount sold, summed over the sales.")
                        .column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, String mdx) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** In the parent-child hierarchy the one employee without a boss, Anna, is the root under the All member,
     * and Ben and Clara are her children.
     */
    @NoQuestion("checks the structure a catalog binds to")
    @ParameterizedTest
    @EnumSource(Art.class)
    void annaIsTheRootAndBenAndClaraWorkForHer(Art art) throws Exception {
        Result result = ask(art, "SELECT {} ON 0, {[Staff].[Staff].[All Staff].Children,"
                + " [Staff].[Staff].[Anna].Children} ON 1 FROM [Sales]");
        assertThat(SmallWorld.names(result, 1)).containsExactly("Anna", "Ben", "Clara");
    }

    /** A boss's value is its own sales plus everyone below: Anna 10 + 20 + 40 + 80 = 150, Ben 20 + 80 = 100,
     * and the leaf David his own 80.
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aBossSumsTheTeamBelow(Art art) throws Exception {
        String shortQuestion = "Amount of Anna, Ben and David";
        String longQuestion = """
                Show the Amount of Anna, of Ben and of David.
                """;
        String typedQuestion = "amount anna ben david";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       {[Staff].[Staff].[Anna], [Staff].[Staff].[Anna].[Ben],
                        [Staff].[Staff].[Anna].[Ben].[David]} ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.number(result, 0, 0)).isEqualTo(150.0);
        assertThat(SmallWorld.number(result, 0, 1)).isEqualTo(100.0);
        assertThat(SmallWorld.number(result, 0, 2)).isEqualTo(80.0);
    }
}
