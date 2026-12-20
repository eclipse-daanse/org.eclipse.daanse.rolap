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
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.common.binding;

import java.util.ArrayList;
import org.eclipse.daanse.olap.api.element.Hierarchy;

import org.eclipse.daanse.olap.api.element.Catalog;

import java.util.List;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Measure;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.element.OlapElementBase;
import org.eclipse.daanse.olap.runtime.RuntimeCatalog;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;
import org.eclipse.daanse.olap.runtime.RuntimeLevel;
import org.eclipse.daanse.olap.runtime.RuntimeMeasure;
import org.eclipse.daanse.olap.runtime.RuntimeMeasureGroup;
import org.eclipse.daanse.olap.runtime.RuntimeMember;

/**
 * The one seam through which the SQL side of ROLAP reads the runtime elements: what it needs of a cube, a level, a
 * stored measure or a member it asks here, typed on the api elements, and never casts to the runtime element classes
 * itself. Only this class knows them.
 *
 * <p>The elements come from the shared binder and this seam reads the family's binding of the element.
 */
public final class Star {

    // An element of the tree the common binder builds keeps the SQL family's binding in family().

    private Star() {
    }

    public static StarCatalogBinding of(Catalog catalog) {
        return ((RuntimeCatalog) catalog).family();
    }

    public static StarCubeBinding of(Cube cube) {
        return ((RuntimeCube) cube).family();
    }

    public static StarHierarchyBinding of(Hierarchy hierarchy) {
        return ((RuntimeHierarchy) hierarchy).family();
    }

    /**
     * The levels of the model of a hierarchy: a parent-child hierarchy of the bound tree shows a level per depth
     * and reads itself whole to know them; the SQL family binds and reads the model's one level.
     */
    public static List<? extends Level> modelLevels(Hierarchy hierarchy) {
        return hierarchy instanceof RuntimeHierarchy bound
                ? bound.ownLevels() : hierarchy.getLevels();
    }

    /** The model's level a level stands for: a depth level of a bound parent-child hierarchy stands for its one level. */
    public static Level modelLevel(Level level) {
        return level instanceof RuntimeLevel bound ? bound.def() : level;
    }

    /** Whether a level is one a bound parent-child hierarchy derived for one depth. */
    public static boolean isDepthLevel(Level level) {
        return level instanceof RuntimeLevel bound && bound.isDepthLevel();
    }

    /** The level in the SQL family: its expressions and its column in the star. */
    public static StarLevelBinding of(Level level) {
        return ((RuntimeLevel) level).family();
    }

    /** The measure group in the SQL family: the star of its facts and the column of each level there. */
    public static StarMeasureGroupBinding of(MeasureGroup group) {
        return ((RuntimeMeasureGroup) group).family();
    }

    /** The group a measure is read in, in the SQL family; {@code null} for a measure of no group (a calculated one). */
    public static StarMeasureGroupBinding groupOf(Member measure) {
        return measure instanceof Measure m
                ? m.getMeasureGroup().map(Star::of).orElse(null) : null;
    }

    /**
     * The group a cube's own facts are read in: the first group that reads them (every group of a cube with facts of its
     * own reads the one star of the cube; a group may have facts of its own). A cube without a star of its own
     * answers as a whole, each level with the column of the first cube its groups read that has it, without a star.
     * {@code null} for no cube.
     */
    public static StarMeasureGroupBinding groupOf(Cube cube) {
        if (cube == null) {
            return null;
        }
        if (readsThroughGroups(cube)) {
            return new FoldedCubeColumns(cube);
        }
        for (MeasureGroup group : cube.getMeasureGroups()) {
            StarMeasureGroupBinding binding = of(group);
            if (binding != null && binding.factCube() == cube) {
                return binding;
            }
        }
        return null;
    }

    public static StarMeasureBinding of(Member measure) {
        return ((RuntimeMeasure) measure).family();
    }

    /** Whether a measure is a stored measure of a cube with facts of its own -- not a virtual cube's view of one. */
    public static boolean isBaseMeasure(Member measure) {
        return isStored(measure) && !of(measure).isVirtualView();
    }

    /**
     * Whether two elements are the same by class and unique name ({@code OlapElementBase.equalsOlapElement}) -- weaker
     * than {@code equals} of a cube level, which also asks for the same cube.
     */
    public static boolean sameElement(OlapElement a,
            OlapElement b) {
        return ((OlapElementBase) a).equalsOlapElement(b);
    }

    /** Whether a level is a level of a cube's use of a hierarchy (it has a column in the cube's star). */
    public static boolean isCubeLevel(Level level) {
        return level instanceof RuntimeLevel p && p.family() != null;
    }

    /**
     * Whether a cube has no star of its own, so that its measures and columns are read in the stars of its
     * measure groups: a cube folded from others (a virtual cube). Asked of the structure, not of the kind;
     * {@code null} is no such cube.
     */
    public static boolean readsThroughGroups(Cube cube) {
        return cube != null && of(cube).star() == null;
    }

    /**
     * The cubes whose facts the groups of a cube read, each once, in the order of the groups: the cube itself
     * for a cube over its own facts, the cubes it draws from for one folded from others.
     */
    public static List<Cube> factCubesOf(Cube cube) {
        List<Cube> cubes = new ArrayList<>();
        for (MeasureGroup group : cube.getMeasureGroups()) {
            StarMeasureGroupBinding binding = of(group);
            if (binding != null && !cubes.contains(binding.factCube())) {
                cubes.add(binding.factCube());
            }
        }
        return cubes;
    }

    /** Whether a hierarchy is a cube's use of one (the star has its columns), not a hierarchy outside any cube. */
    public static boolean isCubeHierarchy(Hierarchy hierarchy) {
        return hierarchy instanceof RuntimeHierarchy p && p.family() != null;
    }

    /** Whether a measure is stored in a star (a column of facts), not computed. */
    public static boolean isStored(Member measure) {
        return measure instanceof RuntimeMeasure p && p.family() != null;
    }

    /** What the SQL side knows of a member: its key. */
    public static MemberKey keyOf(Member member) {
        RuntimeMember provider =
                (RuntimeMember) member;
        return provider::getKey;
    }

    /**
     * Whether the member is a member of a cube's use of a hierarchy -- one the cube's star has columns for -- rather
     * than one of a hierarchy outside the cube, a visual total or a placeholder.
     */
    public static boolean isCubeMember(Member member) {
        return member instanceof RuntimeMember;
    }

    /**
     * The formula of a calculated member the catalog or the query defines, else {@code null}. Other calculated
     * members (visual totals, placeholders) answer {@code null}.
     */
    public static Expression formulaOf(Member member) {
        if (member instanceof RuntimeMember && member.isCalculated()) {
            return member.getExpression();
        }
        return null;
    }
}
