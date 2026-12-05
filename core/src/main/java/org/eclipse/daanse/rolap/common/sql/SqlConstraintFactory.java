/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2004-2005 TONBELLER AG
 * Copyright (C) 2006-2017 Hitachi Vantara and others
 * All Rights Reserved.
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 */

package org.eclipse.daanse.rolap.common.sql;

import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.rolap.common.binding.Star;
import java.util.List;
import java.util.Set;

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.query.NameSegment;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.rolap.common.evaluator.RolapEvaluator;
import org.eclipse.daanse.rolap.common.nativize.RolapNativeCrossJoin;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArgFactory;
import org.eclipse.daanse.rolap.common.sql.MemberChildrenConstraint;
import org.eclipse.daanse.rolap.common.sql.TupleConstraint;
import org.eclipse.daanse.rolap.element.RolapCubeHierarchy;
import org.eclipse.daanse.rolap.common.constraint.ChildByNameConstraint;
import org.eclipse.daanse.rolap.common.constraint.DefaultMemberChildrenConstraint;
import org.eclipse.daanse.rolap.common.constraint.DefaultTupleConstraint;
import org.eclipse.daanse.rolap.common.constraint.DescendantsConstraint;
import org.eclipse.daanse.rolap.common.constraint.SqlContextConstraint;

/**
 * Creates the right constraint for common tasks.
 *
 * @author av
 * @since Nov 21, 2005
 */
public class SqlConstraintFactory {

    private static final SqlConstraintFactory INSTANCE =
        new SqlConstraintFactory();

    /**
     * singleton
     */
    private SqlConstraintFactory() {
    }

    /**
     * Whether native evaluation is on for this evaluator's context.
     *
     * <p>
     * This used to be a static field, refreshed from the JVM-wide singleton on
     * every {@link #instance()} call - one value for every catalog in the server
     * at once. The evaluator knows its own context, so it can be asked directly.
     * Without an evaluator there is nothing to ask, and the default applies.
     * </p>
     */
    private boolean enabled(final Evaluator context) {
        if (context == null) {
            return ConfigConstants.ENABLE_NATIVE_NON_EMPTY_DEFAULT_VALUE;
        }
        boolean nativeNonEmpty = context.getQuery().getConnection().getContext().getConfig().enableNativeNonEmpty();
        return nativeNonEmpty && context.nativeEnabled();
    }

    public static SqlConstraintFactory instance() {
        return INSTANCE;
    }

    public MemberChildrenConstraint getMemberChildrenConstraint(
        Evaluator context)
    {
        if (!enabled(context)
            || !SqlContextConstraint.isValidContext(context, false))
        {
            return DefaultMemberChildrenConstraint.instance();
        }
        return new SqlContextConstraint((RolapEvaluator) context, false);
    }

    public TupleConstraint getLevelMembersConstraint(Evaluator context) {
        return getLevelMembersConstraint(context, null);
    }

    /**
     * Returns a constraint that restricts the members of a level to those that
     * are non-empty in the given context. If the constraint cannot be
     * implemented (say if native constraints are disabled) returns null.
     *
     * @param context Context within which members must be non-empty
     * @param levels  levels being referenced in the current context
     * @return Constraint
     */
    public TupleConstraint getLevelMembersConstraint(
        Evaluator context,
        Level[] levels)
    {
        // consider refactoring to eliminate unnecessary array
        assert levels == null || levels.length == 1
            : "Multi-element Level arrays are not expected here.";
        if (useDefaultTupleConstraint(context, levels)) {
            return DefaultTupleConstraint.instance();
        }
        if (context.isNonEmpty()) {
            Set<CrossJoinArg> joinArgs =
                new CrossJoinArgFactory(false).buildConstraintFromAllAxes(
                    (RolapEvaluator) context, context.getQuery().getConnection().getContext().getConfig().enableNativeFilter());
            if (!joinArgs.isEmpty()) {
                return new RolapNativeCrossJoin.NonEmptyCrossJoinConstraint(
                    joinArgs.toArray(CrossJoinArg[]::new),
                    (RolapEvaluator) context);
            }
        }
        return new SqlContextConstraint((RolapEvaluator) context, false);
    }

    private boolean useDefaultTupleConstraint(
        Evaluator context, Level[] levels)
    {
        if (context == null) {
            return true;
        }
        if (!enabled(context)) {
            return true;
        }
        if (!SqlContextConstraint.isValidContext(
                context, false, levels, false))
        {
            return true;
        }
        final int threshold = context.getQuery().getConnection().getContext()
                .getConfig().levelPreCacheThreshold();
        if (threshold <= 0) {
            return false;
        }
        if (levels != null) {
            long totalCard = 1;
            for (Level level : levels) {
                totalCard *=
                    getLevelCardinality(level);
                if (totalCard > threshold) {
                    return false;
                }
            }
        }
        return true;
    }

    public MemberChildrenConstraint getChildByNameConstraint(
        Member parent,
        NameSegment childName, int levelPreCacheThreshold)
    {
        // Ragged hierarchies span multiple levels, so SQL WHERE does not work
        // there
        if (useDefaultMemberChildrenConstraint(parent, levelPreCacheThreshold)) {
            return DefaultMemberChildrenConstraint.instance();
        }
        return new ChildByNameConstraint(childName);
    }

    public MemberChildrenConstraint getChildrenByNamesConstraint(
        Member parent,
        List<NameSegment> childNames, int levelPreCacheThreshold)
    {
        if (useDefaultMemberChildrenConstraint(parent, levelPreCacheThreshold)) {
            return DefaultMemberChildrenConstraint.instance();
        }
        return new ChildByNameConstraint(childNames);
    }

    private boolean useDefaultMemberChildrenConstraint(Member parent, int levelPreCacheThreshold) {
        boolean nativeNonEmpty = parent.getHierarchy().getDimension().getCatalog().getInternalConnection()
            .getContext().getConfig().enableNativeNonEmpty();
        return !nativeNonEmpty
            || parent.getHierarchy().isRagged()
            || (!isDegenerate(parent.getLevel())
            && levelPreCacheThreshold > 0
            && getChildLevelCardinality(parent) < levelPreCacheThreshold);
    }

    private boolean isDegenerate(Level level) {
        if (Star.isCubeLevel(level)) {
            RolapCubeHierarchy hier = (RolapCubeHierarchy)level
                .getHierarchy();
            return hier.isUsingCubeFact();
        }
        return false;
    }

    private int getChildLevelCardinality(Member parent) {
        Level level = parent.getLevel().getChildLevel();
        if (level == null) {
            // couldn't determine child level, give most pessimistic answer
            return Integer.MAX_VALUE;
        }
        return getLevelCardinality(level);
    }

    private int getLevelCardinality(Level level) {
        return getCatalogReader(level)
            .getLevelCardinality(level, true, true);
    }

    private CatalogReader getCatalogReader(Level level) {
        return level.getHierarchy().getDimension().getCatalog().getCatalogReaderWithDefaultRole();
    }

    /**
     * Returns a constraint that allows to read all children of multiple parents
     * at once using a LevelMember query style. This does not work
     * for parent/child hierarchies.
     *
     * @param parentMembers List of parents (all must belong to same level)
     * @param mcc           The constraint that would return the children for
     *                      each single parent
     * @return constraint
     */
    public TupleConstraint getDescendantsConstraint(
        List<? extends Member> parentMembers,
        MemberChildrenConstraint mcc)
    {
        // a read-only view: the member readers hand their own (ROLAP-typed) lists
        return new DescendantsConstraint(java.util.Collections.unmodifiableList(parentMembers), mcc);
    }
}
