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
 */
package org.eclipse.daanse.rolap.common.binding;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import java.util.Optional;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.StoredMeasure;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;
import org.eclipse.daanse.olap.runtime.RuntimeLevel;
import org.eclipse.daanse.olap.runtime.RuntimeMeasure;
import org.eclipse.daanse.rolap.common.star.RolapStar;

import org.mockito.Answers;
import org.mockito.stubbing.Answer;

/**
 * Mocks of runtime elements that are their own SQL binding: what the SQL side reads through {@link Star}
 * ({@code family()} of a runtime element) and what it asks of the element itself, stubbed on one object, for the
 * unit tests of the SQL side.
 */
public final class Bound {

    /** A level that is its own binding. */
    public interface BoundLevel extends Level, StarLevelBinding {
    }

    /** A hierarchy that is its own binding. */
    public interface BoundHierarchy extends Hierarchy, StarHierarchyBinding {
    }

    /** A cube that is its own binding. */
    public interface BoundCube extends Cube, StarCubeBinding {
        @Override
        Optional<Member> atomicCellCountMeasure();
    }

    /** A stored measure that is its own binding. */
    public interface BoundMeasure extends StoredMeasure, StarMeasureBinding {
    }

    private Bound() {
    }

    /** Answers family() with the mock itself -- the element is its binding -- without a stub, so a factory may be
     *  called inside another stubbing. */
    private static final Answer<Object> SELF_FAMILY = invocation ->
            "family".equals(invocation.getMethod().getName()) && invocation.getArguments().length == 0
                    ? invocation.getMock()
                    : Answers.RETURNS_DEFAULTS.answer(invocation);

    public static BoundLevel level() {
        return (BoundLevel) mock(RuntimeLevel.class, withSettings().extraInterfaces(BoundLevel.class).defaultAnswer(SELF_FAMILY));
    }

    public static BoundHierarchy hierarchy() {
        return (BoundHierarchy) mock(RuntimeHierarchy.class, withSettings().extraInterfaces(BoundHierarchy.class).defaultAnswer(SELF_FAMILY));
    }

    /**
     * A cube over facts of its own: it has a star, as a cube bound by the StarBinder from a physical description has. A
     * cube without one is one folded from others ({@link Star#readsThroughGroups}), which the SQL side reads through its
     * groups.
     */
    public static BoundCube cube() {
        RolapStar star = mock(RolapStar.class);
        return (BoundCube) mock(RuntimeCube.class, withSettings().extraInterfaces(BoundCube.class)
                .defaultAnswer(invocation -> "star".equals(invocation.getMethod().getName())
                        && invocation.getArguments().length == 0 ? star : SELF_FAMILY.answer(invocation)));
    }

    /**
     * A measure group's binding that reads the facts of {@code cube}: its star is the cube's; the columns of its levels
     * are stubbed on the levels with {@code starKeyColumn(group)}.
     */
    public static StarMeasureGroupBinding group(BoundCube cube) {
        return mock(StarMeasureGroupBinding.class, withSettings().defaultAnswer(invocation -> switch (invocation.getMethod().getName()) {
            case "factCube" -> cube;
            case "star" -> cube.star();
            case "factHierarchy" -> invocation.getArgument(0);
            default -> Answers.RETURNS_DEFAULTS.answer(invocation);
        }));
    }

    public static BoundMeasure measure() {
        return (BoundMeasure) mock(RuntimeMeasure.class, withSettings().extraInterfaces(BoundMeasure.class).defaultAnswer(SELF_FAMILY));
    }
}
