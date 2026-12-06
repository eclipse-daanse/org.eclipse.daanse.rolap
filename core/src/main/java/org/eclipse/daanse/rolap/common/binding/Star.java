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

import org.eclipse.daanse.rolap.element.RolapCubeHierarchy;
import org.eclipse.daanse.rolap.element.RolapHierarchy;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.rolap.element.RolapCatalog;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.rolap.api.element.RolapMember;
import org.eclipse.daanse.rolap.element.RolapCube;
import org.eclipse.daanse.rolap.element.RolapCubeLevel;
import org.eclipse.daanse.rolap.element.RolapCubeMember;
import org.eclipse.daanse.rolap.element.RolapLevel;
import org.eclipse.daanse.rolap.element.RolapStoredMeasure;

/**
 * The one seam through which the SQL side of ROLAP reads the runtime elements: what it needs of a cube, a level, a
 * stored measure or a member it asks here, typed on the api elements, and never casts to the ROLAP element classes
 * itself. Only this class knows them.
 *
 * <p>The ROLAP element classes carry their bindings themselves and this seam casts. A cast that fails here fails where
 * the SQL side cast before.
 */
public final class Star {

    // Two trees stand behind this seam: a ROLAP element is its
    // own binding; an element of the tree the common binder builds keeps the SQL family's binding in family().

    private Star() {
    }

    public static StarCatalogBinding of(Catalog catalog) {
        return catalog instanceof RolapCatalog rolap ? rolap
                : ((org.eclipse.daanse.olap.runtime.RuntimeCatalog) catalog).family();
    }

    public static StarCubeBinding of(Cube cube) {
        return cube instanceof RolapCube rolap ? rolap
                : ((org.eclipse.daanse.olap.runtime.RuntimeCube) cube).family();
    }

    public static StarHierarchyBinding of(Hierarchy hierarchy) {
        return hierarchy instanceof RolapHierarchy rolap ? rolap
                : ((org.eclipse.daanse.olap.runtime.RuntimeHierarchy) hierarchy).family();
    }

    /**
     * The levels of the model of a hierarchy: a parent-child hierarchy of the bound tree shows a level per depth
     * and reads itself whole to know them; the SQL family binds and reads the model's one level.
     */
    public static java.util.List<? extends Level> modelLevels(org.eclipse.daanse.olap.api.element.Hierarchy hierarchy) {
        return hierarchy instanceof org.eclipse.daanse.olap.runtime.RuntimeHierarchy bound
                ? bound.ownLevels() : hierarchy.getLevels();
    }

    /** The model's level a level stands for: a depth level of a bound parent-child hierarchy stands for its one level. */
    public static Level modelLevel(Level level) {
        return level instanceof org.eclipse.daanse.olap.runtime.RuntimeLevel bound ? bound.def() : level;
    }

    /** Whether a level is one a bound parent-child hierarchy derived for one depth. */
    public static boolean isDepthLevel(Level level) {
        return level instanceof org.eclipse.daanse.olap.runtime.RuntimeLevel bound && bound.isDepthLevel();
    }

    public static StarLevelBinding of(Level level) {
        return level instanceof RolapLevel rolap ? rolap
                : ((org.eclipse.daanse.olap.runtime.RuntimeLevel) level).family();
    }

    public static StarMeasureBinding of(Member measure) {
        return measure instanceof RolapStoredMeasure rolap ? rolap
                : ((org.eclipse.daanse.olap.runtime.RuntimeMeasure) measure).family();
    }

    /** Whether a measure is a stored measure of a cube with facts of its own -- not a virtual cube's view of one. */
    public static boolean isBaseMeasure(Member measure) {
        return isStored(measure) && !of(measure).isVirtualView();
    }

    /**
     * Whether two elements are the same by class and unique name ({@code OlapElementBase.equalsOlapElement}) -- weaker
     * than {@code equals} of a cube level, which also asks for the same cube.
     */
    public static boolean sameElement(org.eclipse.daanse.olap.api.element.OlapElement a,
            org.eclipse.daanse.olap.api.element.OlapElement b) {
        return ((org.eclipse.daanse.olap.element.OlapElementBase) a).equalsOlapElement(b);
    }

    /** Whether a level is a level of a cube's use of a hierarchy (it has a column in the cube's star). */
    public static boolean isCubeLevel(Level level) {
        return level instanceof RolapCubeLevel
                || level instanceof org.eclipse.daanse.olap.runtime.RuntimeLevel p && p.family() != null;
    }

    /** Whether a cube draws its measures from other cubes; {@code null} is no virtual cube. */
    public static boolean isVirtual(Cube cube) {
        return cube != null && of(cube).isVirtual();
    }

    /** Whether a hierarchy is a cube's use of one (the star has its columns), not a hierarchy outside any cube. */
    public static boolean isCubeHierarchy(Hierarchy hierarchy) {
        return hierarchy instanceof RolapCubeHierarchy
                || hierarchy instanceof org.eclipse.daanse.olap.runtime.RuntimeHierarchy p && p.family() != null;
    }

    /** Whether a measure is stored in a star (a column of facts), not computed. */
    public static boolean isStored(Member measure) {
        return measure instanceof RolapStoredMeasure
                || measure instanceof org.eclipse.daanse.olap.runtime.RuntimeMeasure p && p.family() != null;
    }

    /** What the SQL side knows of a member: its key. */
    public static MemberKey keyOf(Member member) {
        // the member type lives in rolap's api package, which does not depend on the SQL family
        if (member instanceof RolapMember rolap) {
            return rolap::getKey;
        }
        org.eclipse.daanse.olap.runtime.RuntimeMember provider =
                (org.eclipse.daanse.olap.runtime.RuntimeMember) member;
        return provider::getKey;
    }

    /**
     * Whether the member is a member of a cube's use of a hierarchy -- one the cube's star has columns for -- rather
     * than one of a hierarchy outside the cube, a visual total or a placeholder.
     */
    public static boolean isCubeMember(Member member) {
        return member instanceof RolapCubeMember || member instanceof org.eclipse.daanse.olap.runtime.RuntimeMember;
    }

    /**
     * The formula of a calculated member the catalog or the query defines, else {@code null}: ROLAP's
     * RolapCalculatedMember, or a calculated member of the bound tree. Other calculated members of the ROLAP tree
     * (visual totals, placeholders) answer {@code null}, as the checks on RolapCalculatedMember did.
     */
    public static org.eclipse.daanse.olap.api.query.component.Expression formulaOf(Member member) {
        if (member instanceof org.eclipse.daanse.rolap.element.RolapCalculatedMember calculated) {
            return calculated.getFormula().getExpression();
        }
        if (member instanceof org.eclipse.daanse.olap.runtime.RuntimeMember && member.isCalculated()) {
            return member.getExpression();
        }
        return null;
    }
}
