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

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * The SQL family's binding of a measure group. The group reads the star of its fact cube. A level of a cube
 * with facts of its own answers with its own column; a level of a cube folded from others answers with the
 * column of the fact cube's level of the same dimension, hierarchy and name, found once and kept. The level
 * is kept, not its column, so a rebinding of the fact cube's star (StarBinder.rebindOver) reaches the group
 * too. Both a group of the folded cube and the fact cube's own group answer alike: the readers set a measure
 * of the base cube in the context, and its group then answers for the folded cube's levels.
 */
public final class SqlMeasureGroupBinding implements StarMeasureGroupBinding {

    private final MeasureGroup group;
    private final Cube factCube;
    // a level of a folded cube, mapped to the level of the fact cube it stands for (empty: none there)
    private final Map<Level, Optional<Level>> inFactCube = new ConcurrentHashMap<>();

    public SqlMeasureGroupBinding(MeasureGroup group, Cube factCube) {
        this.group = group;
        this.factCube = factCube;
    }

    @Override
    public MeasureGroup group() {
        return group;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Asked of the fact cube each time, not kept: a write in effect binds that cube over another fact source for a
     * while (StarBinder.rebindOver), and the group reads what its cube reads.
     */
    @Override
    public RolapStar star() {
        return Star.of(factCube).star();
    }

    @Override
    public Cube factCube() {
        return factCube;
    }

    @Override
    public Hierarchy factHierarchy(Hierarchy hierarchy) {
        Cube own = hierarchy.getDimension().getCube();
        if (own == factCube || !Star.readsThroughGroups(own)) {
            return hierarchy;
        }
        for (Dimension dimension : factCube.getDimensions()) {
            if (dimension.getName().equals(hierarchy.getDimension().getName())) {
                for (Hierarchy candidate : dimension.getHierarchies()) {
                    if (candidate.getName().equals(hierarchy.getName())) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    /** The level of the fact cube a level stands for: itself unless its cube is folded from others. */
    private Level inFactCube(Level level) {
        Level model = Star.modelLevel(level);
        Cube own = model.getHierarchy().getDimension().getCube();
        if (own == factCube || !Star.readsThroughGroups(own)) {
            return model;
        }
        return inFactCube.computeIfAbsent(model, l -> {
            Hierarchy base = factHierarchy(l.getHierarchy());
            if (base != null) {
                for (Level candidate : Star.modelLevels(base)) {
                    if (candidate.getName().equals(l.getName())) {
                        return Optional.of(candidate);
                    }
                }
            }
            return Optional.empty();
        }).orElse(null);
    }

    @Override
    public RolapStar.Column starKeyColumn(Level level) {
        Level own = inFactCube(level);
        return own == null ? null : Star.of(own).starKeyColumn();
    }

    @Override
    public RolapStar.Column closureColumn(Level level) {
        Level own = inFactCube(level);
        return own == null ? null : ((SqlLevelBinding) Star.of(own)).closureColumn();
    }

    @Override
    public String toString() {
        return "SQL binding of " + group + " over the star of " + factCube.getName();
    }
}
