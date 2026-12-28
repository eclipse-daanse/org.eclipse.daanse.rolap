/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.itests.worlds.ragged;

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
import org.eclipse.daanse.olap.testkit.world.NoQuestion;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld;
import org.eclipse.daanse.rolap.testkit.worlds.SmallWorld.Art;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.util.ArrayList;

/**
 * NON EMPTY CrossJoin over a parent-child hierarchy gives the tuples and values the same staff gives as fixed levels
 * (boss, manager, employee): Anna, Ben, David, Clara, Emil, each with the genres sold below it.
 *
 * <p>Staff: Anna leads Ben and Clara; Ben leads David, Clara leads Emil. Org holds the same as three levels.
 */
@NoQuestion("compares a crossing over a staff tree or a second use with the same over fixed levels")
class AParentChildCrossesAsItsFixedLevelsTest {

    static final String STAFF = """
            employee_id,name,boss_id
            1,Anna,NULL
            2,Ben,1
            3,Clara,1
            4,David,2
            5,Emil,3
            """;

    /** David sold Rock for 80, Emil Pop for 40. */
    static final String SALES = """
            employee_id,genre_id,amount
            4,1,80
            5,2,40
            """;

    static final String GENRE = """
            genre_id,genre
            1,Rock
            2,Pop
            """;

    static final String ORG = """
            employee_id,boss,manager,employee
            4,Anna,Ben,David
            5,Anna,Clara,Emil
            """;

    private static SmallWorld world() {
        return SmallWorld.of(s -> s
                .table("staff", t -> t.column("employee_id", ValueKind.INTEGER).column("name", ValueKind.STRING)
                        .column("boss_id", ValueKind.INTEGER))
                .table("org", t -> t.column("employee_id", ValueKind.INTEGER).column("boss", ValueKind.STRING)
                        .column("manager", ValueKind.STRING).column("employee", ValueKind.STRING))
                .table("genre", t -> t.column("genre_id", ValueKind.INTEGER).column("genre", ValueKind.STRING))
                .table("sales", t -> t.column("employee_id", ValueKind.INTEGER).column("genre_id", ValueKind.INTEGER)
                        .column("amount", ValueKind.INTEGER)))
                .csv("staff", STAFF).csv("sales", SALES).csv("org", ORG).csv("genre", GENRE);
    }

    private static CatalogDef shop(SmallWorld world) {
        TableDef staff = world.table("staff");
        TableDef org = world.table("org");
        TableDef genre = world.table("genre");
        TableDef sales = world.table("sales");
        return Olap.catalog("Shop").schema(world.schema()).cube("Sales", c -> c
                .dimension("Staff", d -> d.hierarchy(h -> h.allMember("All Staff").parentChild()
                        .rows(RelationalSource.Table.of(staff), staff.columnNamed("employee_id"))
                        .parentColumns(new ParentChildColumns(staff.columnNamed("boss_id"), null, null))
                        .level("Employee", l -> l.columns(new LevelColumns(List.of(staff.columnNamed("employee_id")),
                                staff.columnNamed("name"), null, null, List.of(), null)))))
                .dimension("Org", d -> d.hierarchy(h -> h.allMember("All Org")
                        .rows(RelationalSource.Table.of(org), org.columnNamed("employee_id"))
                        .level("Boss", l -> l.column(org.columnNamed("boss")))
                        .level("Manager", l -> l.column(org.columnNamed("manager")))
                        .level("Employee", l -> l.column(org.columnNamed("employee")))))
                .dimension("Genre", d -> d.hierarchy(h -> h.allMember("All Genres")
                        .rows(RelationalSource.Table.of(genre), genre.columnNamed("genre_id"))
                        .level("Genre", l -> l.columns(new LevelColumns(List.of(genre.columnNamed("genre_id")),
                                genre.columnNamed("genre"), null, null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Staff", UsageJoin.by(sales.columnNamed("employee_id")))
                .join("Org", UsageJoin.by(sales.columnNamed("employee_id")))
                .join("Genre", UsageJoin.by(sales.columnNamed("genre_id")))
                .measure("Amount", m -> m.column(sales.columnNamed("amount"))))
                .build();
    }

    private static Result ask(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            return open.execute(mdx);
        }
    }

    /** The messages of the failure, cause after cause, or "ran" when the statement ran. */
    private static String failure(SmallWorld world, Art art, String mdx) throws Exception {
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            open.execute(mdx);
            return "ran";
        } catch (RuntimeException e) {
            StringBuilder messages = new StringBuilder();
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                messages.append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage()).append('\n');
            }
            return messages.toString();
        }
    }


    /** The tuples and values of a NON EMPTY crossing on rows. */
    private static List<Object> crossing(SmallWorld.Opened open, String set) {
        Result result = open.execute("SELECT {[Measures].[Amount]} ON 0, NON EMPTY " + set + " ON 1 FROM [Sales]");
        List<Object> seen = new ArrayList<>(SmallWorld.tuples(result, 1));
        for (int row = 0; row < result.getAxes()[1].getPositions().size(); row++) {
            seen.add(SmallWorld.value(result, 0, row));
        }
        return seen;
    }

    /** Crossing the staff tree with the genres gives the same six non-empty tuples and values as crossing the
     * same people as fixed Boss, Manager, Employee levels (Anna Rock 80, Anna Pop 40, and so on).
     */
    @ParameterizedTest
    @EnumSource(Art.class)
    void theSameTuples(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            List<Object> parentChild = crossing(open,
                    "CrossJoin([Staff].[Staff].[Employee].Members, [Genre].[Genre].[Genre].Members)");
            List<Object> fixed = crossing(open, "CrossJoin(Descendants([Org].[Org].[All Org], [Org].[Org].[Boss],"
                    + " SELF_AND_AFTER), [Genre].[Genre].[Genre].Members)");
            assertThat(parentChild).isEqualTo(fixed).hasSize(12);
        }
    }
}
