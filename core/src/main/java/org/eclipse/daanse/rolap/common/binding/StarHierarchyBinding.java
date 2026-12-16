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
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.rolap.common.member.MemberReader;

/** The hierarchy in the SQL family. Read through {@link Star#of(org.eclipse.daanse.olap.api.element.Hierarchy)}. */
public interface StarHierarchyBinding {

    /**
     * Whether this is a cube's use of a hierarchy built over the closure table of a parent-child hierarchy; its
     * columns are not constrained in a cell request. A hierarchy outside any cube answers false.
     */
    boolean isClosure();

    /**
     * The reader of the hierarchy's members.
     */
    MemberReader memberReader();

    /**
     * Where the hierarchy's rows come from, on the description (HierarchyRows.source); {@code null} when they are
     * columns of the cube's facts.
     */
    RelationalSource relation();

    /**
     * The name of the level whose key identifies a row of the hierarchy's relation (Mondrian uniqueKeyLevelName):
     * from it down, no GROUP BY is needed; {@code null} when not declared.
     */
    String uniqueKeyLevelName();

    /** The cube this is a use in; {@code null} for a hierarchy outside any cube. */
    Cube cube();
}
