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
package org.eclipse.daanse.rolap.star;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.MeasureGroup;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.StarMeasureGroupBinding;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A measure group reads the star of the cube whose facts it holds, and a level of its cube has the column there that
 * the level of that cube has. For a cube with facts of its own that is the cube's own star and the level's
 * own column; for a cube folded from others it is the base cube's star and the column of the base cube's level of the
 * same dimension, hierarchy and name -- what ROLAP looked up on every request as the "base cube" of a level, and what
 * every SQL reader asks the group now.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AMeasureGroupReadsTheStarOfItsFactsTest {

    @Test
    void everyLevelHasTheColumnItsFactCubeGivesIt(Context<?> context) {
        Catalog catalog = context.getConnectionWithDefaultRole().getCatalog();
        int compared = 0;
        for (Cube cube : catalog.getCubes()) {
            for (MeasureGroup group : cube.getMeasureGroups()) {
                StarMeasureGroupBinding binding = Star.of(group);
                assertThat(binding).as("binding of " + group).isNotNull();
                Cube facts = binding.factCube();
                assertThat(binding.star()).as("star of " + group).isSameAs(Star.of(facts).star());
                for (Dimension dimension : cube.getDimensions()) {
                    if (dimension.isMeasures()) {
                        continue;
                    }
                    for (Hierarchy hierarchy : dimension.getHierarchies()) {
                        for (Level level : Star.modelLevels(hierarchy)) {
                            if (!Star.isCubeLevel(level)) {
                                continue;
                            }
                            assertThat(binding.starKeyColumn(level)).as(level.getUniqueName() + " in " + group)
                                    .isSameAs(expected(level, cube, facts));
                            compared++;
                        }
                    }
                }
            }
        }
        assertThat(compared).isGreaterThan(100);
    }

    /**
     * The column a level has where the facts are: its own in the cube that holds them, else the column of the fact
     * cube's level of the same dimension, hierarchy and name.
     */
    private static Object expected(Level level, Cube cube, Cube facts) {
        if (cube == facts) {
            return Star.of(level).starKeyColumn();
        }
        for (Dimension dimension : facts.getDimensions()) {
            if (!dimension.getName().equals(level.getHierarchy().getDimension().getName())) {
                continue;
            }
            for (Hierarchy hierarchy : dimension.getHierarchies()) {
                if (!hierarchy.getName().equals(level.getHierarchy().getName())) {
                    continue;
                }
                for (Level candidate : Star.modelLevels(hierarchy)) {
                    if (candidate.getName().equals(level.getName())) {
                        return Star.of(candidate).starKeyColumn();
                    }
                }
            }
        }
        return null;
    }

    /** "Warehouse and Sales" reads two sets of facts: a group over the star of each base cube. */
    @Test
    void aFoldedCubeReadsTheStarsOfItsBaseCubes(Context<?> context) {
        Catalog catalog = context.getConnectionWithDefaultRole().getCatalog();
        Cube folded = catalog.lookupCube("Warehouse and Sales").orElseThrow();

        assertThat(folded.getMeasureGroups()).extracting(group -> Star.of(group).factCube().getName())
                .containsExactlyInAnyOrder("Sales", "Warehouse");
        for (MeasureGroup group : folded.getMeasureGroups()) {
            Cube base = catalog.lookupCube(Star.of(group).factCube().getName()).orElseThrow();
            assertThat(Star.of(group).star()).isSameAs(Star.of(base).star()).isNotNull();
        }
    }
}
