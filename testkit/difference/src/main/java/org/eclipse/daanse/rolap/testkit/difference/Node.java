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

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * A part of a generated statement: a template with places {@code $0}, {@code $1}, ... for its children, or a list of
 * children joined by a separator. A set or a member knows its hierarchy (a cross join the hierarchies joined by
 * {@code *}), so that the shrinker may put a part in the place of another of the same kind and hierarchy. A part may
 * name simpler templates over the same children, which leave a child out ({@code TopCount($0, 3, $1)} becomes
 * {@code $0}) or an optional clause ({@code NON EMPTY $0} becomes {@code $0}).
 */
public final class Node {

    /** What a part is; parts of one kind and hierarchy stand in for each other. */
    public enum Kind {
        QUERY, FORMULAS, FORMULA, AXES, AXIS, SET, MEMBER, NUMBER, CONDITION, SLICER, TEXT
    }

    private final Kind kind;
    private final String hierarchy;
    private final String template;
    private final String separator;
    private final List<Node> children;
    private final List<String> simpler;

    private Node(Kind kind, String hierarchy, String template, String separator, List<Node> children,
            List<String> simpler) {
        this.kind = kind;
        this.hierarchy = hierarchy;
        this.template = template;
        this.separator = separator;
        this.children = List.copyOf(children);
        this.simpler = List.copyOf(simpler);
    }

    /** A part rendered from a template whose places {@code $i} take the children. */
    public static Node of(Kind kind, String hierarchy, String template, Node... children) {
        return new Node(kind, hierarchy, template, null, List.of(children), List.of());
    }

    /** A part that is text alone. */
    public static Node text(Kind kind, String hierarchy, String text) {
        return new Node(kind, hierarchy, text, null, List.of(), List.of());
    }

    /** A part that joins its children with a separator, between a prefix and a suffix. */
    public static Node list(Kind kind, String hierarchy, String prefix, String separator, String suffix,
            List<Node> children) {
        return new Node(kind, hierarchy, prefix + "\u0000" + suffix, separator, children, List.of());
    }

    /** The same part with simpler templates over the same children. */
    public Node orSimpler(String... templates) {
        List<String> all = new ArrayList<>(simpler);
        all.addAll(List.of(templates));
        return new Node(kind, hierarchy, template, separator, children, all);
    }

    public Kind kind() {
        return kind;
    }

    /** The unique name of the hierarchy of a set or a member, the hierarchies of a cross join; otherwise null. */
    public String hierarchy() {
        return hierarchy;
    }

    public List<Node> children() {
        return children;
    }

    /** The simpler templates the shrinker may try. */
    public List<String> simpler() {
        return simpler;
    }

    public boolean isList() {
        return separator != null;
    }

    /** The same part under another template; the simpler templates go with it, shorter text decides. */
    public Node withTemplate(String other) {
        return new Node(kind, hierarchy, other, separator, children, simpler);
    }

    /** The same part with one child replaced. */
    public Node withChild(int index, Node child) {
        List<Node> replaced = new ArrayList<>(children);
        replaced.set(index, child);
        return new Node(kind, hierarchy, template, separator, replaced, simpler);
    }

    /** The same list without one child. */
    public Node without(int index) {
        List<Node> left = new ArrayList<>(children);
        left.remove(index);
        return new Node(kind, hierarchy, template, separator, left, simpler);
    }

    /** The part at a path of child indexes below this one. */
    public Node at(List<Integer> path) {
        Node node = this;
        for (int index : path) {
            node = node.children.get(index);
        }
        return node;
    }

    /** This tree with the part at a path replaced. */
    public Node replace(List<Integer> path, Node replacement) {
        if (path.isEmpty()) {
            return replacement;
        }
        int index = path.get(0);
        return withChild(index, children.get(index).replace(path.subList(1, path.size()), replacement));
    }

    /** Every path below and including this part, parents before their children. */
    public void paths(List<Integer> prefix, Consumer<List<Integer>> visitor) {
        visitor.accept(List.copyOf(prefix));
        for (int i = 0; i < children.size(); i++) {
            List<Integer> child = new ArrayList<>(prefix);
            child.add(i);
            children.get(i).paths(child, visitor);
        }
    }

    /** The MDX this part stands for. */
    public String render() {
        StringBuilder out = new StringBuilder();
        render(out);
        return out.toString();
    }

    private void render(StringBuilder out) {
        if (separator != null) {
            int split = template.indexOf('\u0000');
            out.append(template, 0, split);
            for (int i = 0; i < children.size(); i++) {
                if (i > 0) {
                    out.append(separator);
                }
                children.get(i).render(out);
            }
            out.append(template, split + 1, template.length());
            return;
        }
        if (children.isEmpty()) {
            // a leaf is text as it is: a member's name may hold a dollar sign and digits
            out.append(template);
            return;
        }
        for (int i = 0; i < template.length(); i++) {
            char c = template.charAt(i);
            if (c == '$' && i + 1 < template.length() && Character.isDigit(template.charAt(i + 1))) {
                int j = i + 1;
                while (j < template.length() && Character.isDigit(template.charAt(j))) {
                    j++;
                }
                children.get(Integer.parseInt(template.substring(i + 1, j))).render(out);
                i = j - 1;
            } else {
                out.append(c);
            }
        }
    }

    @Override
    public String toString() {
        return render();
    }
}
