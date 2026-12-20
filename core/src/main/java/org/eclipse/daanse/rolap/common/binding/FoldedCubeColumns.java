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
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * A cube folded from others, asked for columns as a whole rather than through one of its groups: a level
 * answers with the column of the first cube its groups read that has its hierarchy, and there is no star of
 * its own. This is what a member read without a join to the facts needs where the folded cube itself stands
 * in a base cube's place; it goes with the readers' base-cube search.
 */
final class FoldedCubeColumns implements StarMeasureGroupBinding {

    private final Cube cube;

    FoldedCubeColumns(Cube cube) {
        this.cube = cube;
    }

    @Override
    public MeasureGroup group() {
        return null;
    }

    /** {@inheritDoc} None: a folded cube has no facts of its own. */
    @Override
    public RolapStar star() {
        return null;
    }

    @Override
    public Cube factCube() {
        return cube;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The hierarchy of the same dimension and name in the first cube the groups read that has it.
     */
    @Override
    public Hierarchy factHierarchy(Hierarchy hierarchy) {
        for (Cube candidate : Star.factCubesOf(cube)) {
            for (Dimension dimension : candidate.getDimensions()) {
                if (!dimension.getName().equals(hierarchy.getDimension().getName())) {
                    continue;
                }
                for (Hierarchy own : dimension.getHierarchies()) {
                    if (own.getName().equals(hierarchy.getName())) {
                        return own;
                    }
                }
            }
        }
        return null;
    }

    private Level inBase(Level level) {
        Level model = Star.modelLevel(level);
        Hierarchy base = factHierarchy(model.getHierarchy());
        if (base == null) {
            return null;
        }
        for (Level candidate : Star.modelLevels(base)) {
            if (candidate.getName().equals(model.getName())) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The column of the level in the first base cube that has it; for a cube whose levels have no column of their
     * own -- one over fact tables its groups name -- the column of the first group that reaches it.
     */
    @Override
    public RolapStar.Column starKeyColumn(Level level) {
        Level base = inBase(level);
        RolapStar.Column column = base == null ? null : Star.of(base).starKeyColumn();
        if (column == null) {
            for (MeasureGroup group : cube.getMeasureGroups()) {
                StarMeasureGroupBinding binding = Star.of(group);
                column = binding == null ? null : binding.starKeyColumn(level);
                if (column != null) {
                    return column;
                }
            }
        }
        return column;
    }

    @Override
    public RolapStar.Column closureColumn(Level level) {
        Level base = inBase(level);
        RolapStar.Column column = base == null ? null : ((SqlLevelBinding) Star.of(base)).closureColumn();
        if (column == null) {
            for (MeasureGroup group : cube.getMeasureGroups()) {
                StarMeasureGroupBinding binding = Star.of(group);
                column = binding == null ? null : binding.closureColumn(level);
                if (column != null) {
                    return column;
                }
            }
        }
        return column;
    }
}
