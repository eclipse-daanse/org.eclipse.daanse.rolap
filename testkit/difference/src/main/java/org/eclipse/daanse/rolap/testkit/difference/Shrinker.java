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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

import org.eclipse.daanse.rolap.testkit.difference.Node.Kind;

/**
 * Makes a statement that shows a difference as short as it goes while it still shows it. One step is one of: an
 * optional clause gone (the formulas, the slicer), one element of a list gone, a simpler template of a part, a part
 * replaced by a part of the same kind and hierarchy below it ({@code Filter(S, c)} by {@code S}), a computed number
 * replaced by {@code 1}. The steps are tried shortest result first; the first that still shows the difference is
 * taken, and the search starts again from it, until no step helps or the tries run out.
 */
public final class Shrinker {

    /** The shrunk statement and how many statements the check ran. */
    public record Shrunk(Node node, int tries) {
    }

    private final int budget;

    public Shrinker(int budget) {
        this.budget = budget;
    }

    /** Shrinks while {@code stillDiffers} holds; the check sees rendered MDX. */
    public Shrunk shrink(Node start, Predicate<String> stillDiffers) {
        Node best = start;
        int tries = 0;
        boolean progress = true;
        while (progress && tries < budget) {
            progress = false;
            int length = best.render().length();
            for (Node candidate : candidates(best)) {
                if (candidate.render().length() >= length) {
                    break;
                }
                if (tries >= budget) {
                    break;
                }
                tries++;
                if (stillDiffers.test(candidate.render())) {
                    best = candidate;
                    progress = true;
                    break;
                }
            }
        }
        return new Shrunk(best, tries);
    }

    /** Every tree one step simpler than the given one, shortest first, each text once. */
    static List<Node> candidates(Node root) {
        Map<String, Node> byText = new LinkedHashMap<>();
        root.paths(new ArrayList<>(), path -> {
            Node node = root.at(path);
            if ((node.kind() == Kind.FORMULAS || node.kind() == Kind.SLICER) && !node.render().isEmpty()) {
                add(byText, root.replace(path, Node.text(node.kind(), null, "")));
            }
            if (node.isList()) {
                for (int i = 0; i < node.children().size(); i++) {
                    add(byText, root.replace(path, node.without(i)));
                }
            }
            for (String template : node.simpler()) {
                add(byText, root.replace(path, node.withTemplate(template)));
            }
            if (node.kind() == Kind.SET || node.kind() == Kind.MEMBER || node.kind() == Kind.NUMBER
                    || node.kind() == Kind.CONDITION) {
                node.paths(new ArrayList<>(), below -> {
                    if (!below.isEmpty()) {
                        Node inner = node.at(below);
                        if (inner.kind() == node.kind() && Objects.equals(inner.hierarchy(), node.hierarchy())) {
                            add(byText, root.replace(path, inner));
                        }
                    }
                });
            }
            if (node.kind() == Kind.NUMBER && !node.children().isEmpty()) {
                add(byText, root.replace(path, Node.text(Kind.NUMBER, null, "1")));
            }
        });
        String original = root.render();
        byText.remove(original);
        List<Node> all = new ArrayList<>(byText.values());
        all.sort(Comparator.comparingInt(node -> node.render().length()));
        return all;
    }

    private static void add(Map<String, Node> byText, Node node) {
        byText.putIfAbsent(node.render(), node);
    }
}
