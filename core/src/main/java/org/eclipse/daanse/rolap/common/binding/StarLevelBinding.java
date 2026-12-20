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

import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.sql.SqlExpression;

import java.util.List;
import java.util.Optional;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.model.type.Datatype;

/**
 * The level in the SQL family: its column in the star. Read through {@link Star#of(org.eclipse.daanse.olap.api.element.Level)}.
 *
 * <p>What the api level already answers (all, unique members, parent-child, row count, hide condition) is not
 * repeated here.
 */
public interface StarLevelBinding {

    /**
     * The level of the shared hierarchy this level is a use of (itself for a level outside any cube): every cube
     * that uses the hierarchy reads the same rows for it.
     */
    Level sharedLevel();

    /** The level's key column in the star of its cube; {@code null} for a level of a hierarchy outside any cube. */
    RolapStar.Column starKeyColumn();

    /**
     * The level's key column in the star the group reads: for a level of a cube folded from others the column of the
     * fact cube's level of the same name, else {@link #starKeyColumn()}; {@code null} when there is none, and
     * {@link #starKeyColumn()} for no group.
     */
    RolapStar.Column starKeyColumn(StarMeasureGroupBinding factGroup);

    /** Whether the level is neither ragged nor parent-child: its members are read by a plain query. */
    boolean isSimple();

    /** The expression of the member keys. */
    SqlExpression keyExp();

    /** The SQL type of the key column. */
    Datatype keyDatatype();

    /** The SQL type the key column is declared with in the database description; {@code null} when unknown. */
    Datatype physicalKeyDatatype();

    /** The expressions the members are ordered by; empty when they are ordered by key. */
    List<? extends SqlExpression> ordinalExps();

    /** The expression of a member's parent key (parent-child level). */
    Optional<SqlExpression> parentExp();

    /** The value of the parent column that marks a root (parent-child level); {@code null} when not set. */
    String nullParentValue();

    /** The Java type the key values are read as. */
    BestFitColumnType internalType();

    /** The member properties with their expressions. */
    RolapProperty[] starProperties();

    /** Whether the members are ordered by ordinal expressions of their own (not by key). */
    boolean hasOrdinalExp();

    /** The expression of the member captions, if they have one of their own. */
    Optional<SqlExpression> captionExp();

    /** The expression of the member names, if it is not the key. */
    Optional<SqlExpression> nameExp();

    /**
     * Constrains a cell request to a member of this level (key, or the closure for a parent-child level); true if the
     * request cannot be satisfied; delegates to the level's reader strategy.
     */
    boolean constrainRequest(Member member, StarMeasureGroupBinding factGroup, CellRequest request);
}
