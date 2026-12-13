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
package org.eclipse.daanse.rolap.testkit.difference;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Random;

import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.testkit.difference.Node.Kind;
import org.eclipse.daanse.rolap.testkit.difference.Outcome.Difference;
import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.CubeWords;
import org.eclipse.daanse.rolap.testkit.difference.Ways.Way;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The checker against FoodMart on DuckDB. The standard context gets a switch that changes answers on purpose
 * ({@code nullDenominatorProducesNull}: a division by an empty cell is empty instead of infinite), so the ways must
 * differ where a statement divides by an empty cell, and the shrinker must keep exactly that division.
 */
class TheCheckerOverFoodMartTest {

    private static Ways ways;

    @BeforeAll
    static void foodMart() throws Exception {
        ways = Ways.overFoodMart("duckdb", 60_000, Map.of(ConfigConstants.NULL_DENOMINATOR_PRODUCES_NULL, true));
    }

    @AfterAll
    static void close() throws Exception {
        ways.close();
    }

    /** Unit sales of 1997 over unit sales of 1998, which FoodMart has none of, among other parts. */
    private static Node aDivisionByAnEmptyCell() {
        Node divided = Node.of(Kind.NUMBER, null, "($0 / $1)", Node.text(Kind.NUMBER, null, "[Measures].[Unit Sales]"),
                Node.of(Kind.NUMBER, null, "($0, [Measures].[Unit Sales])",
                        Node.text(Kind.MEMBER, "[Time].[Time]", "[Time].[Time].[1998]")));
        Node formulas = Node.list(Kind.FORMULAS, null, "WITH\n", "\n", "\n", List.of(
                Node.of(Kind.FORMULA, null, "MEMBER [Measures].[F1] AS $0", divided),
                Node.of(Kind.FORMULA, null, "MEMBER [Measures].[F2] AS $0",
                        Node.text(Kind.NUMBER, null, "[Measures].[Store Sales]"))));
        Node columns = Node.list(Kind.SET, "[Measures]", "{", ", ", "}", List.of(
                Node.text(Kind.MEMBER, "[Measures]", "[Measures].[F1]"),
                Node.text(Kind.MEMBER, "[Measures]", "[Measures].[F2]"),
                Node.text(Kind.MEMBER, "[Measures]", "[Measures].[Store Cost]")));
        Node rows = Node.of(Kind.SET, "[Store].[Store]", "Hierarchize($0)",
                Node.text(Kind.SET, "[Store].[Store]", "[Store].[Store].[Store Country].Members"));
        Node axes = Node.list(Kind.AXES, null, "", ",\n", "", List.of(
                Node.of(Kind.AXIS, null, "$0 ON COLUMNS", columns),
                Node.of(Kind.AXIS, null, "NON EMPTY $0 ON ROWS", rows).orSimpler("$0 ON ROWS")));
        Node slicer = Node.of(Kind.SLICER, null, "\nWHERE $0",
                Node.text(Kind.MEMBER, "[Gender].[Gender]", "[Gender].[Gender].[F]")).orSimpler("");
        return Node.of(Kind.QUERY, null, "$0SELECT\n$1\nFROM [Sales]$2", formulas, axes, slicer);
    }

    @Test
    void aSwitchThatChangesAnswersIsFoundAndShrunkToTheDivision() {
        Node query = aDivisionByAnEmptyCell();
        Map<Way, Outcome> outcomes = ways.runAll(query.render());
        Outcome reference = outcomes.get(Way.REFERENCE);
        assertThat(reference.isFailure()).as(reference.failure()).isFalse();
        Difference standard = outcomes.get(Way.STANDARD).against(reference);
        assertThat(standard).isNotNull();
        assertThat(standard.kind()).isEqualTo(Outcome.Kind.VALUE);
        assertThat(outcomes.get(Way.AGGREGATES).against(reference)).as("the aggregate way has no switch").isNull();

        Shrinker.Shrunk shrunk = DifferenceRunner.shrinkAgainst(ways, new Shrinker(200), query, Way.STANDARD,
                Outcome.Kind.VALUE);
        String text = shrunk.node().render();
        assertThat(text).contains(" / ").contains("[Time].[Time].[1998]");
        assertThat(text).doesNotContain("[Measures].[F2]").doesNotContain("WHERE").doesNotContain("Store Cost");
        assertThat(text.length()).isLessThan(query.render().length() / 2);
        assertThat(ways.run(Way.STANDARD, text).against(ways.run(Way.REFERENCE, text)).kind())
                .isEqualTo(Outcome.Kind.VALUE);
    }

    @Test
    void mostGeneratedStatementsRunAndWithoutTheSwitchTheWaysAgree() {
        List<CubeWords> cubes = ways.vocabulary(8).cubes();
        assertThat(cubes).extracting(CubeWords::name).contains("Sales", "Warehouse", "HR");
        int failed = 0;
        int filled = 0;
        for (long seed = 0; seed < 40; seed++) {
            CubeWords cube = cubes.get(new Random(seed).nextInt(cubes.size()));
            String mdx = new Generator(cube, seed).query().render();
            Outcome reference = ways.run(Way.REFERENCE, mdx);
            if (reference.isFailure()) {
                failed++;
            } else if (reference.cells().stream().anyMatch(cell -> cell.value() != null)) {
                filled++;
            }
            // the aggregate way carries no switch: it answers as the reference
            Outcome aggregates = ways.run(Way.AGGREGATES, mdx);
            if (!reference.ranOutOfTime() && !aggregates.ranOutOfTime()) {
                assertThat(aggregates.against(reference)).as("seed %d%n%s", seed, mdx).isNull();
            }
        }
        assertThat(failed).as("statements every way fails").isLessThanOrEqualTo(10);
        assertThat(filled).as("statements with a value").isGreaterThanOrEqualTo(20);
    }
}
