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

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.cache.CachePolicy;
import org.eclipse.daanse.rolap.common.star.HierarchyUsage;
import org.eclipse.daanse.rolap.common.aggmatcher.ExplicitRules;

import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackTable;

/**
 * The cube in the SQL family: its star and what the star knows about it. Read through {@link Star#of(org.eclipse.daanse.olap.api.element.Cube)}.
 *
 * <p>Not sealed: the ROLAP cube implements it, in another package of the same bundle.
 */
public interface StarCubeBinding {

    /** The star of the cube's facts; a virtual cube has none ({@code null}). */
    RolapStar star();

    /**
     * The measure that counts the cube's atomic cells (its fact count), which writeback spreads a written value by
     * (ScenarioImpl.computeAtomicCellCount); nothing for a cube without one.
     */
    Optional<Member> atomicCellCountMeasure();

    /** Whether the cube draws its measures from other cubes rather than from facts of its own. */
    boolean isVirtual();

    /** The cubes a virtual cube draws its measures from; empty for a cube with facts of its own. */
    List<? extends Cube> baseCubes();

    /** The star columns of closure tables (parent-child): a cell request on them is not cached as a plain segment. */
    BitKey closureColumnBitKey();

    /** Drops the cube's cached aggregations when caching is off (only then has it an effect). */
    void clearCachedAggregations();

    /** Empties the calling thread's working stores of this cube's stars, always (per-query hygiene). */
    void clearWorkingStores();

    /** The matching hierarchy of this (base) cube for a hierarchy of a virtual cube: same dimension and name. */
    Hierarchy baseHierarchy(Hierarchy hierarchy);

    /** The cube's cache policy (what of it may be cached and shared). */
    CachePolicy cachePolicy();

    /** Whether the cube's facts carry a session's pending writeback rows (they must not be cached for others). */
    boolean sessionRowsActive();

    /** The cube's catalog reader under the root role (the one the cube keeps). */
    CatalogReader rootReader();

    /** The cube's rules for aggregate tables (explicit tables and excludes), if it has any. */
    Optional<ExplicitRules.Group> aggregationRules();

    /** How the cube uses a hierarchy: foreign key, join and alias of each use, built with the star. */
    HierarchyUsage[] usages(Hierarchy hierarchy);

    /** The table a write goes to, if the cube takes writes. */
    Optional<RolapWritebackTable> writebackTable();
}
