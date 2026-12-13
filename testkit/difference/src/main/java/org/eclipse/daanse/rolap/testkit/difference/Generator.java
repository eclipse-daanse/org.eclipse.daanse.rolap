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

import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.AXES;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.AXIS;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.CONDITION;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.FORMULA;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.FORMULAS;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.MEMBER;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.NUMBER;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.QUERY;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.SET;
import static org.eclipse.daanse.rolap.testkit.difference.Node.Kind.SLICER;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.CubeWords;
import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.HierarchyWords;
import org.eclipse.daanse.rolap.testkit.difference.Vocabulary.LevelWords;

/**
 * Builds one random statement over one cube: formulas (calculated measures, a named set, a calculated member of a
 * hierarchy), one or two axes, a slicer. Every name comes from the {@link Vocabulary}; every set knows how many
 * members it may hold, so that a statement stays small enough to run in every way within seconds. The same seed and
 * the same vocabulary give the same statement.
 */
public final class Generator {

    /** A generated set with the most members it can hold. */
    record Gen(Node node, int size) {
    }

    private static final String[] CONSTANTS = { "0", "1", "100", "1000", "10000", "50000" };
    private static final String[] ORDERS = { "BDESC", "BASC", "DESC", "ASC" };
    private static final String[] AGGREGATES = { "Sum", "Avg", "Max", "Min" };
    private static final String[] OPERATORS = { " + ", " - ", " * ", " / " };

    private final CubeWords cube;
    private final Random random;
    private final List<String> formulaMeasures = new ArrayList<>();
    private final Map<String, String> namedSets = new HashMap<>();
    private final Map<String, String> calculatedMembers = new HashMap<>();
    private int names;

    public Generator(CubeWords cube, long seed) {
        this.cube = cube;
        this.random = new Random(seed);
    }

    /** One statement over the cube. */
    public Node query() {
        List<HierarchyWords> pool = new ArrayList<>(cube.hierarchies());
        Collections.shuffle(pool, random);
        HierarchyWords rows = pool.remove(0);
        HierarchyWords crossed = pool.size() > 2 && random.nextInt(4) == 0 ? pool.remove(0) : null;
        HierarchyWords sliced = !pool.isEmpty() && random.nextBoolean() ? pool.remove(0) : null;
        HierarchyWords slicedToo = sliced != null && !pool.isEmpty() && random.nextInt(4) == 0 ? pool.remove(0) : null;

        List<Node> formulas = new ArrayList<>();
        int measures = random.nextInt(3);
        for (int i = 0; i < measures; i++) {
            formulas.add(measureFormula());
        }
        if (random.nextInt(4) == 0) {
            formulas.add(namedSet(rows));
        }
        if (random.nextInt(5) == 0) {
            HierarchyWords target = sliced != null && random.nextBoolean() ? sliced : rows;
            formulas.add(calculatedMember(target));
        }
        Node with = formulas.isEmpty() ? Node.text(FORMULAS, null, "")
                : Node.list(FORMULAS, null, "WITH\n", "\n", "\n", formulas);

        // where the measures stand: on columns (most), in the slicer, or nowhere (the default measure)
        int shape = random.nextInt(20);
        List<Node> axes = new ArrayList<>();
        Node measureInSlicer = null;
        if (shape < 12) {
            axes.add(axis("COLUMNS", measureSet()));
            axes.add(axis("ROWS", dimensionAxis(rows, crossed)));
        } else if (shape < 17) {
            axes.add(axis("COLUMNS", set(rows, 2, 30).node()));
            if (crossed != null) {
                axes.add(axis("ROWS", set(crossed, 2, 60).node()));
            }
            measureInSlicer = measureLeaf();
        } else {
            axes.add(axis("COLUMNS", dimensionAxis(rows, crossed)));
        }
        Node select = Node.list(AXES, null, "", ",\n", "", axes);
        Node where = slicer(sliced, slicedToo, measureInSlicer);
        return Node.of(QUERY, null, "$0SELECT\n$1\nFROM " + cube.bracketed() + "$2", with, select, where);
    }

    private Node axis(String name, Node set) {
        if (random.nextInt(3) == 0) {
            return Node.of(AXIS, null, "NON EMPTY $0 ON " + name, set).orSimpler("$0 ON " + name);
        }
        return Node.of(AXIS, null, "$0 ON " + name, set);
    }

    private Node dimensionAxis(HierarchyWords rows, HierarchyWords crossed) {
        if (crossed == null) {
            return set(rows, 3, 200).node();
        }
        Gen left = set(rows, 2, 20);
        Gen right = set(crossed, 2, Math.max(1, 200 / Math.max(1, left.size())));
        String key = rows.uniqueName() + "*" + crossed.uniqueName();
        String form = switch (random.nextInt(3)) {
        case 0 -> "CrossJoin($0, $1)";
        case 1 -> "$0 * $1";
        default -> "NonEmptyCrossJoin($0, $1)";
        };
        return Node.of(SET, key, form, left.node(), right.node()).orSimpler("$0", "$1");
    }

    private Node measureSet() {
        List<String> all = new ArrayList<>(cube.measures());
        all.addAll(formulaMeasures);
        Collections.shuffle(all, random);
        // the formulas of this statement first: they are what it is about
        List<Node> chosen = new ArrayList<>();
        for (String formula : formulaMeasures) {
            chosen.add(Node.text(MEMBER, "[Measures]", formula));
        }
        int more = 1 + random.nextInt(2);
        for (String measure : all) {
            if (chosen.size() >= formulaMeasures.size() + more) {
                break;
            }
            if (!formulaMeasures.contains(measure)) {
                chosen.add(Node.text(MEMBER, "[Measures]", measure));
            }
        }
        return Node.list(SET, "[Measures]", "{", ", ", "}", chosen);
    }

    private Node slicer(HierarchyWords sliced, HierarchyWords slicedToo, Node measure) {
        List<Node> parts = new ArrayList<>();
        if (sliced != null && slicedToo == null && measure == null && random.nextInt(3) == 0) {
            // a compound slicer: two members of one hierarchy
            List<Node> members = List.of(memberLiteral(sliced), memberLiteral(sliced));
            Node set = Node.list(SET, sliced.uniqueName(), "{", ", ", "}", members);
            return Node.of(SLICER, null, "\nWHERE $0", set).orSimpler("");
        }
        if (sliced != null) {
            parts.add(slicerMember(sliced));
        }
        if (slicedToo != null) {
            parts.add(slicerMember(slicedToo));
        }
        if (measure != null) {
            parts.add(measure);
        }
        if (parts.isEmpty()) {
            return Node.text(SLICER, null, "");
        }
        Node tuple = Node.list(Node.Kind.TEXT, null, "(", ", ", ")", parts);
        return Node.of(SLICER, null, "\nWHERE $0", tuple).orSimpler("");
    }

    private Node slicerMember(HierarchyWords hierarchy) {
        String calculated = calculatedMembers.get(hierarchy.uniqueName());
        if (calculated != null && random.nextBoolean()) {
            return Node.text(MEMBER, hierarchy.uniqueName(), calculated);
        }
        return memberLiteral(hierarchy);
    }

    private Node measureFormula() {
        String name = "[Measures].[F" + (++names) + "]";
        Node number = number(3);
        String head = "MEMBER " + name + " AS $0";
        String tail = switch (random.nextInt(4)) {
        case 0 -> ", FORMAT_STRING = '#,##0.00'";
        case 1 -> ", SOLVE_ORDER = " + random.nextInt(5);
        default -> "";
        };
        formulaMeasures.add(name);
        Node formula = Node.of(FORMULA, null, head + tail, number);
        return tail.isEmpty() ? formula : formula.orSimpler(head);
    }

    private Node namedSet(HierarchyWords hierarchy) {
        String name = "[S" + (++names) + "]";
        Node set = set(hierarchy, 2, 40).node();
        namedSets.put(hierarchy.uniqueName(), name);
        return Node.of(FORMULA, null, "SET " + name + " AS $0", set);
    }

    private Node calculatedMember(HierarchyWords hierarchy) {
        String name = hierarchy.uniqueName() + ".[C" + (++names) + "]";
        Node set = set(hierarchy, 1, 20).node();
        calculatedMembers.put(hierarchy.uniqueName(), name);
        return Node.of(FORMULA, null, "MEMBER " + name + " AS Aggregate($0)", set);
    }

    /** A set of one hierarchy with at most {@code max} members. */
    Gen set(HierarchyWords h, int depth, int max) {
        String key = h.uniqueName();
        int choice = random.nextInt(depth > 0 ? 22 : 8);
        switch (choice) {
        case 1: {
            int n = 2 + random.nextInt(3);
            List<Node> members = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                members.add(memberLiteral(h));
            }
            return new Gen(Node.list(SET, key, "{", ", ", "}", members), n);
        }
        case 2: {
            LevelWords level = levelUpTo(h, max);
            if (level != null) {
                return new Gen(Node.text(SET, key, level.uniqueName() + ".Members"), level.cardinality());
            }
            break;
        }
        case 3: {
            int i = random.nextInt(h.levels().size());
            if (i + 1 < h.levels().size() && children(h, i, i + 1) <= max) {
                Node parent = Node.text(MEMBER, key, pickMember(h.levels().get(i)));
                return new Gen(Node.of(SET, key, "$0.Children", parent), children(h, i, i + 1));
            }
            break;
        }
        case 4: {
            int i = random.nextInt(h.levels().size());
            int j = i + 1 + random.nextInt(Math.max(1, h.levels().size() - i));
            if (j < h.levels().size() && children(h, i, j) <= max) {
                Node member = Node.text(MEMBER, key, pickMember(h.levels().get(i)));
                return new Gen(Node.of(SET, key, "Descendants($0, " + h.levels().get(j).uniqueName() + ")", member),
                        children(h, i, j));
            }
            break;
        }
        case 5: {
            String named = namedSets.get(key);
            if (named != null) {
                return new Gen(Node.text(SET, key, named), 40);
            }
            break;
        }
        case 6: {
            LevelWords level = levelUpTo(h, max);
            if (level != null && level.members().size() >= 2) {
                Node from = Node.text(MEMBER, key, pickMember(level));
                Node to = Node.text(MEMBER, key, pickMember(level));
                return new Gen(Node.of(SET, key, "{$0 : $1}", from, to), level.cardinality());
            }
            break;
        }
        case 7:
            return new Gen(Node.of(SET, key, "Ascendants($0)", memberLiteral(h)), h.levels().size());
        case 8: {
            Gen inner = set(h, depth - 1, max);
            return new Gen(Node.of(SET, key, "Filter($0, $1)", inner.node(), condition(h, 2)), inner.size());
        }
        case 9, 10: {
            Gen inner = set(h, depth - 1, max * 4);
            int n = 1 + random.nextInt(5);
            String function = choice == 9 ? "TopCount" : "BottomCount";
            return new Gen(Node.of(SET, key, function + "($0, " + n + ", $1)", inner.node(), number(2)), n);
        }
        case 11: {
            Gen inner = set(h, depth - 1, max);
            String order = ORDERS[random.nextInt(ORDERS.length)];
            return new Gen(Node.of(SET, key, "Order($0, $1, " + order + ")", inner.node(), number(2)), inner.size());
        }
        case 12, 13: {
            Gen inner = set(h, depth - 1, max * 4);
            int n = 1 + random.nextInt(4);
            String function = choice == 12 ? "Head" : "Tail";
            return new Gen(Node.of(SET, key, function + "($0, " + n + ")", inner.node()), n);
        }
        case 14: {
            Gen inner = set(h, depth - 1, max);
            return new Gen(Node.of(SET, key, "Hierarchize($0)", inner.node()), inner.size());
        }
        case 15, 16, 19: {
            Gen left = set(h, depth - 1, max / 2 + 1);
            Gen right = set(h, depth - 1, max / 2 + 1);
            String form = switch (choice) {
            case 15 -> "Except($0, $1)";
            case 16 -> random.nextBoolean() ? "Union($0, $1)" : "{$0, $1}";
            default -> "Intersect($0, $1)";
            };
            return new Gen(Node.of(SET, key, form, left.node(), right.node()), left.size() + right.size());
        }
        case 17: {
            Gen inner = set(h, depth - 1, max);
            return new Gen(Node.of(SET, key, "NonEmpty($0, {$1})", inner.node(), measureLeaf()), inner.size());
        }
        case 18: {
            Gen inner = set(h, depth - 1, max);
            return new Gen(Node.of(SET, key, "Distinct($0)", inner.node()), inner.size());
        }
        case 20: {
            Gen inner = set(h, depth - 1, max * 4);
            int n = 1 + random.nextInt(4);
            return new Gen(Node.of(SET, key, "Subset($0, " + random.nextInt(2) + ", " + n + ")", inner.node()), n);
        }
        case 21: {
            Gen inner = set(h, depth - 1, max);
            int percent = 10 + random.nextInt(80);
            return new Gen(Node.of(SET, key, "TopPercent($0, " + percent + ", $1)", inner.node(), number(1)),
                    inner.size());
        }
        default:
            break;
        }
        return new Gen(Node.list(SET, key, "{", ", ", "}", List.of(memberLiteral(h))), 1);
    }

    /** A number: a measure, a constant, arithmetic, an aggregate over a set, a tuple, a condition's choice. */
    Node number(int depth) {
        int choice = random.nextInt(depth > 0 ? 14 : 3);
        switch (choice) {
        case 1:
            if (!formulaMeasures.isEmpty()) {
                return Node.text(NUMBER, null, pick(formulaMeasures));
            }
            break;
        case 2:
            return Node.text(NUMBER, null, CONSTANTS[random.nextInt(CONSTANTS.length)]);
        case 3, 4: {
            String operator = OPERATORS[random.nextInt(OPERATORS.length)];
            return Node.of(NUMBER, null, "($0" + operator + "$1)", number(depth - 1), number(depth - 1));
        }
        case 5: {
            HierarchyWords h = anyHierarchy();
            String function = AGGREGATES[random.nextInt(AGGREGATES.length)];
            return Node.of(NUMBER, null, function + "($0, $1)", set(h, depth - 1, 50).node(), number(depth - 1));
        }
        case 6: {
            HierarchyWords h = anyHierarchy();
            String form = random.nextBoolean() ? "Count($0)" : "Count($0, EXCLUDEEMPTY)";
            return Node.of(NUMBER, null, form, set(h, depth - 1, 50).node());
        }
        case 7: {
            HierarchyWords h = anyHierarchy();
            return Node.of(NUMBER, null, "($0, $1)", member(h, depth - 1), measureLeaf());
        }
        case 8:
            return Node.of(NUMBER, null, "IIf($0, $1, $2)", condition(anyHierarchy(), depth - 1), number(depth - 1),
                    number(depth - 1));
        case 9:
            return Node.of(NUMBER, null, "CoalesceEmpty($0, 0)", number(depth - 1));
        case 10: {
            HierarchyWords h = anyHierarchy();
            Node stored = Node.text(MEMBER, "[Measures]", pick(cube.storedMeasures()));
            return Node.of(NUMBER, null, "Aggregate($0, $1)", set(h, depth - 1, 30).node(), stored);
        }
        case 11: {
            HierarchyWords h = anyHierarchy();
            return Node.of(NUMBER, null, "Rank($0, $1)", member(h, 0), set(h, depth - 1, 50).node());
        }
        case 12: {
            HierarchyWords h = anyHierarchy();
            LevelWords level = h.levels().get(random.nextInt(h.levels().size()));
            return Node.of(NUMBER, null, "Sum(PeriodsToDate(" + level.uniqueName() + ", $0), $1)", member(h, 0),
                    number(depth - 1));
        }
        case 13: {
            HierarchyWords h = anyHierarchy();
            return Node.of(NUMBER, null, "$0.Level.Ordinal", member(h, depth - 1));
        }
        default:
            break;
        }
        return measureLeaf();
    }

    /** A member of the hierarchy: a name, the current member, a navigation from it. */
    Node member(HierarchyWords h, int depth) {
        String key = h.uniqueName();
        Node current = Node.text(MEMBER, key, key + ".CurrentMember");
        int choice = random.nextInt(depth > 0 ? 11 : 3);
        switch (choice) {
        case 1:
            return current;
        case 2: {
            String calculated = calculatedMembers.get(key);
            return calculated != null ? Node.text(MEMBER, key, calculated) : current;
        }
        case 3:
            return Node.of(MEMBER, key, "$0.Parent", member(h, depth - 1));
        case 4:
            return Node.of(MEMBER, key, "$0.PrevMember", member(h, depth - 1));
        case 5:
            return Node.of(MEMBER, key, "$0.FirstChild", member(h, depth - 1));
        case 6:
            return Node.text(MEMBER, key, key + ".DefaultMember");
        case 7: {
            LevelWords level = h.levels().get(random.nextInt(h.levels().size()));
            return Node.of(MEMBER, key, "Ancestor($0, " + level.uniqueName() + ")", member(h, depth - 1));
        }
        case 8: {
            LevelWords level = h.levels().get(random.nextInt(h.levels().size()));
            return Node.of(MEMBER, key, "ParallelPeriod(" + level.uniqueName() + ", 1, $0)", member(h, depth - 1));
        }
        case 9: {
            LevelWords level = h.levels().get(random.nextInt(h.levels().size()));
            return Node.of(MEMBER, key, "OpeningPeriod(" + level.uniqueName() + ", $0)", member(h, depth - 1));
        }
        case 10:
            return Node.of(MEMBER, key, random.nextBoolean() ? "$0.Lag(1)" : "$0.Lead(1)", member(h, depth - 1));
        default:
            return memberLiteral(h);
        }
    }

    /** A condition over numbers or members. */
    Node condition(HierarchyWords h, int depth) {
        int choice = random.nextInt(depth > 0 ? 8 : 4);
        String constant = CONSTANTS[random.nextInt(CONSTANTS.length)];
        return switch (choice) {
        case 0 -> Node.of(CONDITION, null, "$0 > $1", number(depth - 1), number(depth - 1));
        case 1 -> Node.of(CONDITION, null, "$0 < " + constant, number(depth - 1));
        case 2 -> Node.of(CONDITION, null, "$0 >= " + constant, number(depth - 1));
        case 3 -> Node.of(CONDITION, null, "IsEmpty($0)", number(depth - 1));
        case 4 -> Node.of(CONDITION, null, "NOT ($0)", condition(h, depth - 1));
        case 5 -> Node.of(CONDITION, null, "($0 AND $1)", condition(h, depth - 1), condition(h, depth - 1));
        case 6 -> Node.of(CONDITION, null, "($0 OR $1)", condition(h, depth - 1), condition(h, depth - 1));
        default -> Node.of(CONDITION, null, h.uniqueName() + ".CurrentMember IS $0", memberLiteral(h));
        };
    }

    private Node measureLeaf() {
        return Node.text(NUMBER, null, pick(cube.measures()));
    }

    private Node memberLiteral(HierarchyWords h) {
        LevelWords level = h.levels().get(random.nextInt(h.levels().size()));
        return Node.text(MEMBER, h.uniqueName(), pickMember(level));
    }

    /** A member of the level, mostly one with data: a statement over empty cells shows little. */
    private String pickMember(LevelWords level) {
        if (!level.filled().isEmpty() && random.nextInt(5) != 0) {
            return pick(level.filled());
        }
        return pick(level.members());
    }

    private HierarchyWords anyHierarchy() {
        return cube.hierarchies().get(random.nextInt(cube.hierarchies().size()));
    }

    private LevelWords levelUpTo(HierarchyWords h, int max) {
        List<LevelWords> fitting = new ArrayList<>();
        for (LevelWords level : h.levels()) {
            if (level.cardinality() <= max) {
                fitting.add(level);
            }
        }
        return fitting.isEmpty() ? null : pick(fitting);
    }

    /** About how many members of level {@code to} lie below one member of level {@code from}. */
    private static int children(HierarchyWords h, int from, int to) {
        int above = Math.max(1, h.levels().get(from).cardinality());
        return (h.levels().get(to).cardinality() + above - 1) / above;
    }

    private <T> T pick(List<T> list) {
        return list.get(random.nextInt(list.size()));
    }
}
