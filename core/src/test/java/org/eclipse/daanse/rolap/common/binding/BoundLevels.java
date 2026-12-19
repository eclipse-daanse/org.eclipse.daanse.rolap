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

import static org.mockito.Mockito.lenient;

import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.rolap.element.RolapProperty;

/**
 * A level of a hierarchy fixture for the SQL side's unit tests: the hierarchy's live list of levels gives the parent and the child by depth, the flags say All and
 * unique, the key and parent expressions are the binding's.
 */
public final class BoundLevels {

    public static final int ALL = 1;
    public static final int UNIQUE = 2;

    private BoundLevels() {
    }

    /**
     * @param hierarchy the hierarchy whose {@code getLevels()} is the live list the level is added to
     * @param flags     {@link #ALL} and {@link #UNIQUE}
     */
    public static Bound.BoundLevel level(Hierarchy hierarchy, String name, int depth, SqlExpression keyExp,
            SqlExpression parentExp, int flags) {
        Bound.BoundLevel level = Bound.level();
        lenient().when(level.getHierarchy()).thenReturn(hierarchy);
        lenient().when(level.getName()).thenReturn(name);
        lenient().when(level.getUniqueName()).thenAnswer(i -> hierarchy.getUniqueName() + ".[" + name + "]");
        lenient().when(level.getDepth()).thenReturn(depth);
        lenient().when(level.isAll()).thenReturn((flags & ALL) != 0);
        lenient().when(level.isUnique()).thenReturn((flags & UNIQUE) != 0);
        lenient().when(level.isParentChild()).thenReturn(parentExp != null);
        lenient().when(level.keyExp()).thenReturn(keyExp);
        lenient().when(level.parentExp()).thenReturn(Optional.ofNullable(parentExp));
        lenient().when(level.captionExp()).thenReturn(Optional.empty());
        lenient().when(level.nameExp()).thenReturn(Optional.empty());
        lenient().doReturn(List.of()).when(level).ordinalExps();
        lenient().when(level.starProperties()).thenReturn(RolapProperty.emptyArray);
        lenient().doAnswer(i -> depth == 0 ? null : hierarchy.getLevels().get(depth - 1)).when(level).getParentLevel();
        lenient().doAnswer(i -> depth + 1 < hierarchy.getLevels().size() ? hierarchy.getLevels().get(depth + 1) : null)
                .when(level).getChildLevel();
        return level;
    }
}
