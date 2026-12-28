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
package org.eclipse.daanse.rolap.itests.worlds.fun.sort;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.metadata.Olap;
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
 * Hierarchize orders the members of a parent-child hierarchy depth first, also two pieces that do not hang together:
 * David (under Ben) comes before Clara, and Ben before his David.
 */
class HierarchizeInAParentChildHierarchyTest {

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
                .dimension("Staff", d -> d.hierarchy(h -> h.allMember("All Staff").parentChild()
                        .rows(RelationalSource.Table.of(staff), staff.columnNamed("employee_id"))
                        .parentColumns(new ParentChildColumns(staff.columnNamed("boss_id"), null, null))
                        .level("Employee", l -> l.columns(new LevelColumns(List.of(staff.columnNamed("employee_id")),
                                staff.columnNamed("name"), null, null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Staff", UsageJoin.by(sales.columnNamed("employee_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(Art art, Ask query) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(query);
        }
    }

    /** Hierarchize of Clara and David (under Ben) puts David before Clara, as Ben comes before Clara in the staff
     * tree. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void depthFirst(Art art) throws Exception {
        String shortQuestion = "Amount of Clara and David arranged by the staff tree";
        String longQuestion = """
                Show the Amount of Clara and of David, arranged by the staff tree, each person before the people below
                them.
                """;
        String typedQuestion = "clara and david amount in staff tree order";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Hierarchize({[Staff].[Staff].[Anna].[Clara],
                                    [Staff].[Staff].[Anna].[Ben].[David]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("David", "Clara");
    }

    /** Hierarchize puts Ben before his David and both before Clara: Ben, David, Clara. */
    @ParameterizedTest
    @EnumSource(Art.class)
    void aBossBeforeTheOnesBelow(Art art) throws Exception {
        String shortQuestion = "Amount of Clara, David and Ben arranged by the staff tree";
        String longQuestion = """
                Show the Amount of Clara, of David and of Ben, arranged by the staff tree, each person before the people
                below them.
                """;
        String typedQuestion = "amount clara, david, ben in staff order";
        String mdx = """
                SELECT {[Measures].[Amount]} ON COLUMNS,
                       Hierarchize({[Staff].[Staff].[Anna].[Clara],
                                    [Staff].[Staff].[Anna].[Ben].[David],
                                    [Staff].[Staff].[Anna].[Ben]}) ON ROWS
                FROM [Sales]
                """;
        Result result = ask(art, Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
        assertThat(SmallWorld.names(result, 1)).containsExactly("Ben", "David", "Clara");
    }
}
