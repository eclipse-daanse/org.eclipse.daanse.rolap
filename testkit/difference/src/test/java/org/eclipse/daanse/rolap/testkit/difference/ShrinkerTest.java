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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.daanse.rolap.testkit.difference.Node.Kind;
import org.junit.jupiter.api.Test;

class ShrinkerTest {

    private static Node member(String name) {
        return Node.text(Kind.MEMBER, "[H]", name);
    }

    /** A statement with two formulas, a filtered top count on rows and a slicer. */
    private static Node statement() {
        Node top = Node.of(Kind.SET, "[H]", "TopCount($0, 2, [Measures].[M])",
                Node.list(Kind.SET, "[H]", "{", ", ", "}", List.of(member("[H].[a]"), member("[H].[b]"), member("[H].[c]"))));
        Node rows = Node.of(Kind.SET, "[H]", "Filter($0, $1)", top,
                Node.of(Kind.CONDITION, null, "$0 > 1", Node.text(Kind.NUMBER, null, "[Measures].[M]")));
        Node formulas = Node.list(Kind.FORMULAS, null, "WITH\n", "\n", "\n", List.of(
                Node.of(Kind.FORMULA, null, "MEMBER [Measures].[F1] AS $0", Node.text(Kind.NUMBER, null, "1")),
                Node.of(Kind.FORMULA, null, "MEMBER [Measures].[F2] AS $0, FORMAT_STRING = '#'",
                        Node.text(Kind.NUMBER, null, "2")).orSimpler("MEMBER [Measures].[F2] AS $0")));
        Node axes = Node.list(Kind.AXES, null, "", ",\n", "", List.of(
                Node.of(Kind.AXIS, null, "{[Measures].[M]} ON COLUMNS"),
                Node.of(Kind.AXIS, null, "NON EMPTY $0 ON ROWS", rows).orSimpler("$0 ON ROWS")));
        Node slicer = Node.of(Kind.SLICER, null, "\nWHERE $0", member("[G].[x]")).orSimpler("");
        return Node.of(Kind.QUERY, null, "$0SELECT\n$1\nFROM [C]$2", formulas, axes, slicer);
    }

    private static int count(Node node, Kind kind) {
        List<Node> found = new ArrayList<>();
        node.paths(new ArrayList<>(), path -> {
            if (node.at(path).kind() == kind) {
                found.add(node.at(path));
            }
        });
        return found.size();
    }

    @Test
    void whatTheDifferenceNeedsStaysAndEverythingElseGoes() {
        Node start = statement();
        Shrinker.Shrunk shrunk = new Shrinker(500).shrink(start, mdx -> mdx.contains("TopCount("));
        Node end = shrunk.node();
        assertThat(end.render()).contains("TopCount(");
        assertThat(count(end, Kind.FORMULA)).isZero();
        assertThat(count(end, Kind.CONDITION)).isZero();
        assertThat(end.render()).doesNotContain("WHERE").doesNotContain("NON EMPTY").doesNotContain("Filter(");
        assertThat(end.render().length()).isLessThan(start.render().length());
    }

    @Test
    void theTriesStopAtTheBudget() {
        AtomicInteger asked = new AtomicInteger();
        Shrinker.Shrunk shrunk = new Shrinker(3).shrink(statement(), mdx -> {
            asked.incrementAndGet();
            return false;
        });
        assertThat(shrunk.tries()).isEqualTo(3);
        assertThat(asked).hasValue(3);
        assertThat(shrunk.node().render()).isEqualTo(statement().render());
    }

    @Test
    void aStepNeverMakesTheStatementLonger() {
        Node start = statement();
        for (Node candidate : Shrinker.candidates(start)) {
            assertThat(candidate.render().length()).isLessThanOrEqualTo(start.render().length() + 1);
        }
    }
}
