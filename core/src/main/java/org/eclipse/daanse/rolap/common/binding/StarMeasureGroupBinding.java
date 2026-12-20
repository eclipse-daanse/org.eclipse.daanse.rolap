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

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * A measure group in the SQL family: the star its facts are read from, and the column a level of its cube has
 * there.
 *
 * <p>The group, not the cube, reads facts: its fact cube is the cube whose star holds the group's facts, and
 * a level of a cube that draws on it answers with the column of the same level of that cube.
 */
public interface StarMeasureGroupBinding {

    /** The group bound. */
    MeasureGroup group();

    /** The star of the group's facts. */
    RolapStar star();

    /** The cube whose star holds the facts: the cube that shows the group, or the base cube of a fold. */
    Cube factCube();

    /**
     * The star column a level of the group's cube is constrained by when this group's facts are read; {@code null}
     * for a level the facts do not reach.
     */
    RolapStar.Column starKeyColumn(Level level);

    /**
     * The hierarchy of the fact cube a hierarchy stands for: itself, unless its cube is folded from others;
     * then the fact cube's hierarchy of the same dimension and name, {@code null} when it has none.
     */
    Hierarchy factHierarchy(Hierarchy hierarchy);

    /** The column of the closure of a parent-child level, as {@link #starKeyColumn(Level)}. */
    RolapStar.Column closureColumn(Level level);

    /**
     * A name for the facts the group reads: it orders the sub-selects of a reader over several groups, one per set of
     * facts, and tells two groups apart -- the fact cube's name, or, for a group over a fact table of its own, the
     * cube's name and the group's.
     */
    default String factsKey() {
        return factCube().getName();
    }

    /**
     * A stored measure that names this group's facts in an evaluator's context, which a reader sets to join the
     * group's fact table: the fact cube's first stored measure, or the group's own for a group over a fact table of its
     * own; {@code null} where there is none.
     */
    default Member contextMeasure() {
        for (Member measure : factCube().getMeasures()) {
            if (!measure.isCalculated()) {
                return measure;
            }
        }
        return null;
    }
}
