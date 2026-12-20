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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.rolap.common.aggmatcher.ExplicitRules;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * The SQL family's binding of a measure group over a fact table of its own: a star of its own, and the column
 * each level of its cube has there -- held by the group, not by the level, since the level of a cube over two
 * fact tables has a column in each. The StarBinder registers the hierarchies the group reaches in the group's
 * star, joined by the group's own foreign keys.
 */
public final class SqlFactTableGroupBinding implements StarMeasureGroupBinding {

    private final MeasureGroup group;
    private final Cube cube;
    private final RolapStar star;
    private final Map<Level, RolapStar.Column> columns;
    private final RolapStar.Measure factCount;
    private final List<SqlUsageBinding> usages;
    private final Supplier<Optional<
            ExplicitRules.Group>> rules;
    private volatile Optional<ExplicitRules.Group> madeRules;

    /**
     * @param columns   the star column of each model level the group reaches
     * @param factCount the measure that counts the rows of the group's fact table
     * @param usages    how the group's facts join the hierarchies it reaches
     * @param rules     the aggregation rules of the group's facts, made when first asked
     */
    public SqlFactTableGroupBinding(MeasureGroup group, Cube cube, RolapStar star, Map<Level, RolapStar.Column> columns,
            RolapStar.Measure factCount, List<SqlUsageBinding> usages,
            Supplier<Optional<ExplicitRules.Group>> rules) {
        this.group = group;
        this.cube = cube;
        this.star = star;
        this.columns = Map.copyOf(columns);
        this.factCount = factCount;
        this.usages = List.copyOf(usages);
        this.rules = rules;
    }

    /**
     * The usages by which the group's facts join a hierarchy -- by its name, dimension-qualified where the hierarchy is
     * named (as {@code SqlCubeBinding.usages}); what the aggregate-table recognizer matches foreign keys by.
     */
    public SqlUsageBinding[] usages(Hierarchy hierarchy) {
        String name = hierarchy.getName();
        if (!name.equals(hierarchy.getDimension().getName())) {
            name = hierarchy.getDimension().getName() + "." + name;
        }
        List<SqlUsageBinding> found = new ArrayList<>();
        for (SqlUsageBinding usage : usages) {
            if (usage.hierarchyName().equals(name)) {
                found.add(usage);
            }
        }
        return found.toArray(new SqlUsageBinding[0]);
    }

    /** The aggregation rules of the group's facts, made once, when first asked. */
    public Optional<ExplicitRules.Group> aggregationRules() {
        Optional<ExplicitRules.Group> made = madeRules;
        if (made == null) {
            synchronized (this) {
                made = madeRules;
                if (made == null) {
                    madeRules = made = rules.get();
                }
            }
        }
        return made;
    }

    @Override
    public MeasureGroup group() {
        return group;
    }

    @Override
    public RolapStar star() {
        return star;
    }

    /** {@inheritDoc} The cube that shows the group: its facts are the group's own, not those of another cube. */
    @Override
    public Cube factCube() {
        return cube;
    }

    @Override
    public RolapStar.Column starKeyColumn(Level level) {
        return level == null ? null : columns.get(Star.modelLevel(level));
    }

    /** {@inheritDoc} Its own cube's: the group's levels are the cube's levels. */
    @Override
    public Hierarchy factHierarchy(Hierarchy hierarchy) {
        return hierarchy;
    }

    /** {@inheritDoc} None: a closure is registered in the star of a cube's own facts only. */
    @Override
    public RolapStar.Column closureColumn(Level level) {
        return null;
    }

    @Override
    public String factsKey() {
        return cube.getName() + "\u0000" + group.getName();
    }

    @Override
    public Member contextMeasure() {
        for (Member measure : group.getMeasures()) {
            if (!measure.isCalculated()) {
                return measure;
            }
        }
        return null;
    }

    /** The measure that counts the rows of the group's fact table. */
    public RolapStar.Measure factCount() {
        return factCount;
    }

    @Override
    public String toString() {
        return "SQL binding of " + group + " over a fact table of its own";
    }
}
