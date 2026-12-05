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

    private Star() {
    }

    public static StarCatalogBinding of(Catalog catalog) {
        return (RolapCatalog) catalog;
    }

    public static StarCubeBinding of(Cube cube) {
        return (RolapCube) cube;
    }

    public static StarHierarchyBinding of(Hierarchy hierarchy) {
        return (RolapHierarchy) hierarchy;
    }

    public static StarLevelBinding of(Level level) {
        return (RolapLevel) level;
    }

    public static StarMeasureBinding of(Member measure) {
        return (RolapStoredMeasure) measure;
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
        return level instanceof RolapCubeLevel;
    }

    /** Whether a cube draws its measures from other cubes; {@code null} is no virtual cube. */
    public static boolean isVirtual(Cube cube) {
        return cube != null && of(cube).isVirtual();
    }

    /** Whether a hierarchy is a cube's use of one (the star has its columns), not a hierarchy outside any cube. */
    public static boolean isCubeHierarchy(Hierarchy hierarchy) {
        return hierarchy instanceof RolapCubeHierarchy;
    }

    /** Whether a measure is stored in a star (a column of facts), not computed. */
    public static boolean isStored(Member measure) {
        return measure instanceof RolapStoredMeasure;
    }

    /** What the SQL side knows of a member: its key. */
    public static MemberKey keyOf(Member member) {
        // the member type lives in rolap's api package, which does not depend on the SQL family
        RolapMember rolap = (RolapMember) member;
        return rolap::getKey;
    }

    /**
     * Whether the member is a member of a cube's use of a hierarchy -- one the cube's star has columns for -- rather
     * than one of a hierarchy outside the cube, a visual total or a placeholder.
     */
    public static boolean isCubeMember(Member member) {
        return member instanceof RolapCubeMember;
    }
}
