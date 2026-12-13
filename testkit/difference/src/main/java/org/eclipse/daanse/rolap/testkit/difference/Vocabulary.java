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

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;

/**
 * The names a generated statement may use, read from the catalog: per cube its stored and calculated measures and its
 * hierarchies, per hierarchy its levels, per level how many members it has, a sample of their unique names and a
 * sample of those with data in the cube, which a statement prefers. Only names the catalog has go into a statement,
 * so a statement that fails fails for what it does, not for a name.
 */
public record Vocabulary(List<CubeWords> cubes) {

    /** Levels up to this many members are asked which of them hold data; larger ones are not. */
    private static final int FILLED_UP_TO = 20_000;

    /** A cube by name, with its measures (unique names) and its hierarchies other than the measures. */
    public record CubeWords(String name, List<String> storedMeasures, List<String> calculatedMeasures,
            List<HierarchyWords> hierarchies) {

        /** The name as MDX writes it. */
        public String bracketed() {
            return "[" + name.replace("]", "]]") + "]";
        }

        /** Every measure, stored first. */
        public List<String> measures() {
            List<String> all = new ArrayList<>(storedMeasures);
            all.addAll(calculatedMeasures);
            return all;
        }
    }

    /** A hierarchy by unique name, whether it has an all member, with its levels from the top. */
    public record HierarchyWords(String uniqueName, boolean hasAll, List<LevelWords> levels) {

        /** The members of the top level: the all member or the roots. */
        public List<String> roots() {
            return levels.get(0).members();
        }
    }

    /**
     * A level by unique name, its depth, how many members it has, a sample of them, and a sample of those that hold
     * data in the cube (under its default measure).
     */
    public record LevelWords(String uniqueName, int depth, int cardinality, List<String> members,
            List<String> filled) {
    }

    /** Reads the vocabulary of every cube the connection sees, at most {@code sample} members a level. */
    public static Vocabulary of(Connection connection, int sample) {
        CatalogReader reader = connection.getCatalogReader();
        List<CubeWords> cubes = new ArrayList<>();
        for (Cube cube : reader.getCubes()) {
            List<String> stored = new ArrayList<>();
            List<String> calculated = new ArrayList<>();
            for (Member measure : cube.getMeasures()) {
                if (measure.isVisible()) {
                    (measure.isCalculated() ? calculated : stored).add(measure.getUniqueName());
                }
            }
            List<HierarchyWords> hierarchies = new ArrayList<>();
            for (Hierarchy hierarchy : cube.getHierarchies()) {
                if (hierarchy.getDimension().isMeasures() || !hierarchy.isVisible()) {
                    continue;
                }
                List<LevelWords> levels = new ArrayList<>();
                for (Level level : hierarchy.getLevels()) {
                    List<Member> members = reader.getLevelMembers(level, false);
                    List<String> names = new ArrayList<>();
                    int step = Math.max(1, members.size() / Math.max(1, sample));
                    for (int i = 0; i < members.size() && names.size() < sample; i += step) {
                        Member member = members.get(i);
                        if (!member.isNull() && !member.isCalculated() && member.isVisible()) {
                            names.add(member.getUniqueName());
                        }
                    }
                    if (names.isEmpty()) {
                        break;
                    }
                    List<String> filled = members.size() <= FILLED_UP_TO
                            ? sample(filledMembers(connection, cube, level), sample)
                            : List.of();
                    levels.add(new LevelWords(level.getUniqueName(), level.getDepth(), members.size(), names, filled));
                }
                if (!levels.isEmpty()) {
                    hierarchies.add(new HierarchyWords(hierarchy.getUniqueName(), hierarchy.hasAll(), levels));
                }
            }
            if (!stored.isEmpty() && hierarchies.size() >= 2) {
                cubes.add(new CubeWords(cube.getName(), stored, calculated, hierarchies));
            }
        }
        return new Vocabulary(List.copyOf(cubes));
    }

    /** The members of a level that hold data in the cube; none when the question fails. */
    private static List<String> filledMembers(Connection connection, Cube cube, Level level) {
        String mdx = "SELECT NON EMPTY " + level.getUniqueName() + ".Members ON COLUMNS FROM ["
                + cube.getName().replace("]", "]]") + "]";
        try {
            Result result = connection.execute(connection.parseQuery(mdx));
            try {
                List<String> names = new ArrayList<>();
                for (Position position : result.getAxes()[0].getPositions()) {
                    Member member = position.get(0);
                    if (!member.isCalculated() && !member.isNull()) {
                        names.add(member.getUniqueName());
                    }
                }
                return names;
            } finally {
                result.close();
            }
        } catch (RuntimeException failed) {
            return List.of();
        }
    }

    private static List<String> sample(List<String> all, int sample) {
        List<String> names = new ArrayList<>();
        int step = Math.max(1, all.size() / Math.max(1, sample));
        for (int i = 0; i < all.size() && names.size() < sample; i += step) {
            names.add(all.get(i));
        }
        return names;
    }
}
