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
package org.eclipse.daanse.rolap.itests.worlds.parentchild;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.ElementType;
import org.eclipse.daanse.olap.knowledge.CatalogKnowledge.Target;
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
 * A parent-child hierarchy shows a level per depth, as Analysis Services shows it, and its one level of the model holds
 * every depth in the order of the hierarchy.
 */
class AParentChildHierarchyShowsALevelPerDepthTest {

    static final String STAFF = """
            employee_id,name,boss_id
            1,Anna,NULL
            2,Ben,1
            3,Clara,1
            4,David,2
            """;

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
        return Olap.catalog("Shop").schema(world.schema())
                .description("A shop where Anna is the boss of Ben and Clara, and Ben the boss of David.")
                .knowledgePackage(SmallWorld.VOCABULARY, SmallWorld.vocabulary())
                .knowledge(k -> k.imports(SmallWorld.VOCABULARY, "sales",
                        Target.in("Sales", ElementType.MEASURE, "[Measures].[Amount]")))
                .cube("Sales", c -> c.description("What the staff sold, by person.")
                .dimension("Staff", d -> d.description("Who reports to whom.")
                        .hierarchy(h -> h.allMember("All Staff").parentChild()
                        .rows(RelationalSource.Table.of(staff), staff.columnNamed("employee_id"))
                        .parentColumns(new ParentChildColumns(staff.columnNamed("boss_id"), null, null))
                        .level("Employee", l -> l.columns(LevelColumns.of(staff.columnNamed("employee_id"),
                                staff.columnNamed("name"), null, List.of(), null)))))
                .facts(RelationalSource.Table.of(sales))
                .join("Staff", UsageJoin.by(sales.columnNamed("employee_id")))
                .measure("Amount", m -> m.description("The amount a person sold.").column(sales.columnNamed("amount"))))
                .build();
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void theDepthsAndTheLevelOfTheModel(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "All employees";
            String longQuestion = """
                    List every employee of the staff, at every depth of the reporting line.
                    """;
            String typedQuestion = "all employees";
            String mdx = """
                    SELECT [Staff].[Staff].[Employee].Members ON COLUMNS
                    FROM [Sales]
                    """;
            Result members = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            Hierarchy staff = members.getAxes()[0].getPositions().get(0).get(0).getHierarchy();
            CatalogReader reader = open.connection().getCatalogReader().withLocus();
            List<Level> levels = reader.getHierarchyLevels(staff);
            assertThat(levels).extracting(Level::getName).containsExactly("(All)", "Employee Level 02",
                    "Employee Level 03", "Employee Level 04");
            assertThat(reader.getLevelMembers(levels.get(2), false)).extracting(Member::getName)
                    .containsExactly("Ben", "Clara");
            assertThat(SmallWorld.names(members, 0)).containsExactly("Anna", "Ben", "David", "Clara");
            assertThat(members.getAxes()[0].getPositions().stream().map(p -> p.get(0).getUniqueName()))
                    .containsExactly("[Staff].[Staff].[Anna]", "[Staff].[Staff].[Anna].[Ben]",
                            "[Staff].[Staff].[Anna].[Ben].[David]", "[Staff].[Staff].[Anna].[Clara]");
        }
    }

    @ParameterizedTest
    @EnumSource(Art.class)
    void aMemberSumsItsSubtree(Art art) throws Exception {
        SmallWorld world = world();
        try (SmallWorld.Opened open = world.open(art, shop(world))) {
            String shortQuestion = "Amount of Ben's team";
            String longQuestion = """
                    Show the Amount of Ben, who reports to Anna, together with everyone below Ben.
                    """;
            String typedQuestion = "ben team amount";
            String mdx = """
                    SELECT {[Measures].[Amount]} ON COLUMNS
                    FROM [Sales]
                    WHERE [Staff].[Staff].[Anna].[Ben]
                    """;
            Result result = open.execute(Ask.of(shortQuestion, longQuestion, typedQuestion, mdx));
            assertThat(SmallWorld.number(result, 0)).isEqualTo(100.0);
        }
    }
}
