/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2004-2005 TONBELLER AG
 * Copyright (C) 2006-2017 Hitachi Vantara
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

package org.eclipse.daanse.rolap.common.nativize;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Cube;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.eclipse.daanse.rolap.common.binding.StarMeasureGroupBinding;

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.evaluator.NativeEvaluator;
import org.eclipse.daanse.olap.api.function.FunctionDefinition;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.fun.VanishesWithFacts;
import org.eclipse.daanse.olap.function.def.nonemptycrossjoin.NonEmptyCrossJoinFunDef;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.constraint.MeasureConflictDetector;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.rolap.common.constraint.SqlContextConstraint;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.MemberListCrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.TupleConstraint;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * Creates a {@link org.eclipse.daanse.olap.api.evaluator.NativeEvaluator} that evaluates NON EMPTY
 * CrossJoin in SQL. The generated SQL will join the dimension tables with
 * the fact table and return all combinations that have a
 * corresponding row in the fact table. The current context (slicer) is
 * used for filtering (WHERE clause in SQL). This very effective computes
 * queries like
 *
 *
 *   SELECT ...
 *   NON EMTPY Crossjoin(
 *       [product].[name].members,
 *       [customer].[name].members) ON ROWS
 *   FROM [Sales]
 *   WHERE ([store].[store #14])
 *
 *
 * where both, customer.name and product.name have many members, but the
 * resulting crossjoin only has few.
 *
 * The implementation currently can not handle sets containting
 * parent/child hierarchies, ragged hierarchies, calculated members and
 * the ALL member. Otherwise all
 *
 * @author av
 * @since Nov 21, 2005
 */
public class RolapNativeCrossJoin extends RolapNativeSet {

    public RolapNativeCrossJoin(BooleanSupplier enableNativeCrossJoin, int nativeTupleCacheMaxTuples) {
        super(nativeTupleCacheMaxTuples);
        super.setEnabled(enableNativeCrossJoin);
    }

    /**
     * Constraint that restricts the result to the current context.
     *
     * If the current context contains calculated members, silently ignores
     * them. This means means that too many members are returned, but this does
     * not matter, because the {@link org.eclipse.daanse.olap.result.NonEmptyResult} will
     * filter out these later.
     */
    public static class NonEmptyCrossJoinConstraint extends SetConstraint {
        public NonEmptyCrossJoinConstraint(
            CrossJoinArg[] args,
            EvaluatorImpl evaluator)
        {
            // Cross join ignores calculated members, including the ones from
            // the slicer.
            super(args, evaluator, false);
        }

        public Member findMember(Object key) {
            for (CrossJoinArg arg : args) {
                if (arg instanceof MemberListCrossJoinArg crossJoinArg) {
                    final List<Member> memberList =
                        crossJoinArg.getMembers();
                    for (Member rolapMember : memberList) {
                        if (key.equals(Star.keyOf(rolapMember).key())) {
                            return rolapMember;
                        }
                    }
                }
            }
            return null;
        }
    }

    @Override
	protected boolean restrictMemberTypes() {
        return false;
    }

    @Override
	protected NativeEvaluator createEvaluator(
        EvaluatorImpl evaluator,
        FunctionDefinition fun,
        Expression[] args, final boolean enableNativeFilter)
    {
        if (!isEnabled()) {
            // native crossjoins were explicitly disabled, so no need
            // to alert about not using them
            return null;
        }
        // A measure that navigates a hierarchy (a measure at Time.PrevMember) conflicts with the context member of that
        // hierarchy. Read over the whole hierarchy instead -- a superset of the non-empty tuples -- and let the caller
        // check each tuple against the cells (NativeEvaluator.complete()). A conflict with a fixed member still refuses
        // below.
        Set<Hierarchy> open = hierarchiesToLeaveOpen(evaluator);
        if (open.isEmpty()) {
            NativeEvaluator evaluated = createEvaluatorInContext(evaluator, fun, args, enableNativeFilter, open);
            if (evaluated instanceof SetEvaluator set && aCellMeasureFixesMembers(evaluator)) {
                set.answersMoreThanAsked();
            }
            return evaluated;
        }
        final int savepoint = evaluator.savepoint();
        try {
            for (Hierarchy hierarchy : open) {
                evaluator.setContext(hierarchy.getAllMember());
            }
            NativeEvaluator evaluated = createEvaluatorInContext(evaluator, fun, args, enableNativeFilter, open);
            if (evaluated instanceof SetEvaluator set) {
                set.answersMoreThanAsked();
            }
            return evaluated;
        } finally {
            evaluator.restore(savepoint);
        }
    }

    /**
     * Whether a calculated measure of the cells fixes members ({@code ([Promotions].[Unbeatable Price Savers],
     * [Measures].[Store Cost])}): its cell has a value only where the facts carry those members, so the read -- facts at
     * the tuple, whatever the fixed members -- answers more tuples than have a value, and the caller checks each one
     * against the cells. A fixed member of a hierarchy the crossing reads refuses the read before (MeasureConflictDetector).
     */
    private static boolean aCellMeasureFixesMembers(EvaluatorImpl evaluator) {
        Set<Member> cellMeasures = VanishesWithFacts.cellMeasures(evaluator.getQuery());
        Set<Member> measures = cellMeasures != null ? cellMeasures : evaluator.getQuery().getMeasuresMembers();
        return MeasureConflictDetector.getMembersDecidingEmptiness(measures).stream()
                .anyMatch(member -> !member.isMeasure());
    }

    /**
     * The hierarchies the measures of the query navigate against the context, to be read over whole; none when a
     * measure conflicts with a fixed member, or when a formula holds a ValidMeasure (the check of the cells keeps every
     * tuple there, so a superset would stay one).
     */
    private static Set<Hierarchy> hierarchiesToLeaveOpen(
            EvaluatorImpl evaluator) {
        Set<Member> measures = evaluator.getQuery().getMeasuresMembers();
        for (Member measure : measures) {
            if (measure.isCalculated() && Util.containsValidMeasure(
                    measure.getExpression())) {
                return Set.of();
            }
        }
        Set<Hierarchy> open =
                MeasureConflictDetector.hierarchiesNavigatedAgainst(measures, evaluator.getMembers());
        return open == null ? Set.of() : open;
    }

    /**
     * Whether two of the levels read their keys from one table under two aliases, in the star of a measure group the
     * query reads: the aliases of a role-playing dimension belong to the group, so the group is asked.
     */
    private static boolean twoAliasesOfOneTable(EvaluatorImpl evaluator, List<Level> levels) {
        List<StarMeasureGroupBinding> groups =
                SqlContextConstraint.measureGroupsOf(evaluator.getQuery());
        List<StarMeasureGroupBinding> asked =
                groups.isEmpty() ? Collections.singletonList(null) : groups;
        for (StarMeasureGroupBinding group : asked) {
            Map<String, String> aliasByTable = new HashMap<>();
            for (Level level : levels) {
                RolapStar.Column column = group == null
                        ? Star.of(level).starKeyColumn() : Star.of(level).starKeyColumn(group);
                if (column == null || column.getTable() == null || column.getTable().getTableName() == null) {
                    continue;
                }
                String alias = column.getTable().getAlias();
                String earlier = aliasByTable.putIfAbsent(column.getTable().getTableName(), alias);
                if (earlier != null && !earlier.equals(alias)) {
                    return true;
                }
            }
        }
        return false;
    }

    private NativeEvaluator createEvaluatorInContext(
        EvaluatorImpl evaluator,
        FunctionDefinition fun,
        Expression[] args, final boolean enableNativeFilter,
        Set<Hierarchy> open)
    {
        Cube cube = evaluator.getCube();

        List<CrossJoinArg[]> allArgs =
            crossJoinArgFactory()
                .checkCrossJoin(evaluator, fun, args, false);

        // checkCrossJoinArg returns a list of CrossJoinArg arrays.  The first
        // array is the CrossJoin dimensions.  The second array, if any,
        // contains additional constraints on the dimensions. If either the list
        // or the first array is null, then native cross join is not feasible.
        if (allArgs == null || allArgs.isEmpty() || allArgs.getFirst() == null) {
            // Something in the arguments to the crossjoin prevented
            // native evaluation; may need to alert
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "arguments not supported");
            return null;
        }

        CrossJoinArg[] cjArgs = allArgs.getFirst();

        // check if all CrossJoinArgs are "All" members or Calc members
        // "All" members do not have relational expression, and Calc members
        // in the input could produce incorrect results.
        //
        // If NECJ only has AllMembers, or if there is at least one CalcMember,
        // then sql evaluation is not possible.
        int countNonNativeInputArg = 0;

        for (CrossJoinArg arg : cjArgs) {
            if (arg instanceof MemberListCrossJoinArg cjArg) {
                if (cjArg.hasAllMember() || cjArg.isEmptyCrossJoinArg()) {
                    ++countNonNativeInputArg;
                }
                if (cjArg.hasCalcMembers()) {
                    countNonNativeInputArg = cjArgs.length;
                    break;
                }
            }
        }

        if (countNonNativeInputArg == cjArgs.length) {
            // If all inputs contain "All" members; or
            // if all inputs are MemberListCrossJoinArg with empty member list
            // content, then native evaluation is not feasible.
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "either all arguments contain the ALL member, or empty member lists, or one has a calculated member");
            return null;
        }

        if (isPreferInterpreter(cjArgs, true)) {
            // Native evaluation wouldn't buy us anything, so no
            // need to alert
            return null;
        }

        // Verify that args are valid
        List<Level> levels = new ArrayList<>();
        for (CrossJoinArg cjArg : cjArgs) {
            Level level = cjArg.getLevel();
            if (level != null) {
                // Only add non null levels. These levels have real
                // constraints.
                levels.add(level);
            }
        }

        // Two levels whose keys sit in one table under two aliases (a role-playing dimension: Order Date and Ship Date
        // over one day table) are one read the SQL builder cannot shape; it would throw at execution, after the
        // evaluator was chosen. The function form CrossJoin() meets this as the operator * does, since both run
        // natively.
        if (twoAliasesOfOneTable(evaluator, levels)) {
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "two usages of one table in one read (role-playing dimension)");
            return null;
        }

        // A hierarchy left open must not be one the crossjoin enumerates: a measure navigating it (a running sum over
        // the months, a previous period) has a value at a member without facts, which a read joined to the facts never
        // gives -- the read would be smaller, not larger, than the tuples asked for
        for (Level level : levels) {
            if (open.contains(level.getHierarchy())) {
                alertCrossJoinNonNative(
                    evaluator,
                    fun,
                    "a calculated measure navigates a hierarchy the crossjoin enumerates");
                return null;
            }
        }

        // the measures of the cells: a helper measure of a filter or an order (Pentaho Analyzer's context members)
        // shows no cell and decides no emptiness here
        Set<Member> cellMeasures = VanishesWithFacts.cellMeasures(evaluator.getQuery());
        if (MeasureConflictDetector.fixesAMemberOfALevelRead(
                cellMeasures != null ? cellMeasures : evaluator.getQuery().getMeasuresMembers(), cjArgs))
        {
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "a calculated measure of the cells fixes a member of a hierarchy the crossjoin reads");
            return null;
        }
        if (MeasureConflictDetector.measuresConflictWithMembers(
                evaluator.getQuery().getMeasuresMembers(), cjArgs))
        {
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "One or more calculated measures conflict with crossjoin args");
            return null;
        }

        if (Star.readsThroughGroups(cube)
            && !evaluator.getQuery().nativeCrossJoinVirtualCube())
        {
            // Something in the query at large (namely, some unsupported
            // function on the [Measures] dimension) prevented native
            // evaluation with virtual cubes; may need to alert
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "not all functions on [Measures] dimension supported");
            return null;
        }

        // the hierarchies left open are read whole and the tuples checked against the cells after: a measure over the
        // previous period stays inside the read there (VanishesWithFacts), while a literal still has a value outside it
        if (!NonEmptyCrossJoinConstraint.isValidContext(
                evaluator,
                false,
                levels.toArray(Level[]::new),
                restrictMemberTypes(),
                open))
        {
            alertCrossJoinNonNative(
                evaluator,
                fun,
                "Slicer context does not support native crossjoin.");
            return null;
        }

        // join with fact table will always filter out those members
        // that dont have a row in the fact table
        if (!evaluator.isNonEmpty()) {
            return null;
        }

        LOGGER.debug("using native crossjoin");

        // Create a new evaluation context, eliminating any outer context for
        // the dimensions referenced by the inputs to the NECJ
        // (otherwise, that outer context would be incorrectly intersected
        // with the constraints from the inputs).
        String rows = rowContextKeepsFromNative(evaluator, cjArgs);
        if (rows != null) {
            return null;
        }
        final int savepoint = evaluator.savepoint();

        try {
            overrideContext(evaluator, cjArgs, null);

            // Use the combined CrossJoinArg for the tuple constraint,
            // which will be translated to the SQL WHERE clause.
            CrossJoinArg[] cargs = combineArgs(allArgs);

            // Now construct the TupleConstraint that contains both the CJ
            // dimensions and the additional filter on them. It will make a
            // copy of the evaluator.
            TupleConstraint constraint =
                buildConstraint(evaluator, fun, cargs, enableNativeFilter);
            // Use the just the CJ CrossJoiArg for the evaluator context,
            // which will be translated to select list in sql.
            final CatalogReader schemaReader = evaluator.getCatalogReader();
            SetEvaluator set = new SetEvaluator(cjArgs, schemaReader, constraint);
            if (readsItsLevelsApart(evaluator, cjArgs)) {
                set.answersMoreThanAsked();
            }
            return set;
        } finally {
            evaluator.restore(savepoint);
        }
    }

    /**
     * Whether a cube over several measure groups reads the levels in groups of their own: the levels the same groups
     * reach are read together, and the groups are crossed (SqlTupleReader). The crossing holds tuples no group has facts
     * for -- months of the warehouse beside the media of the sales, where Promotion Media does not reach the warehouse
     * -- so the caller checks them against the cells.
     */
    private static boolean readsItsLevelsApart(EvaluatorImpl evaluator, CrossJoinArg[] cjArgs) {
        if (!Star.readsThroughGroups(evaluator.getCube())) {
            return false;
        }
        List<StarMeasureGroupBinding> groups =
                SqlContextConstraint.measureGroupsOf(evaluator.getQuery());
        Set<StarMeasureGroupBinding> first = null;
        for (CrossJoinArg arg : cjArgs) {
            Level level = arg.getLevel();
            if (level == null || level.isAll()) {
                continue;
            }
            Set<StarMeasureGroupBinding> reaching =
                    new HashSet<>();
            for (StarMeasureGroupBinding group : groups) {
                if (group.factHierarchy(level.getHierarchy()) != null) {
                    reaching.add(group);
                }
            }
            if (first == null) {
                first = reaching;
            } else if (!first.equals(reaching)) {
                return true;
            }
        }
        return false;
    }

    private Set<Member> getCJArgMembers(CrossJoinArg[] cjArgs) {
        Set<Member> members = new HashSet<>();
         for (CrossJoinArg arg : cjArgs) {
             if (arg.getMembers() != null) {
                 members.addAll(arg.getMembers());
             }
         }
         return members;
    }


    CrossJoinArg[] combineArgs(
        List<CrossJoinArg[]> allArgs)
    {
        CrossJoinArg[] cjArgs = allArgs.getFirst();
        if (allArgs.size() == 2) {
            CrossJoinArg[] predicateArgs = allArgs.get(1);
            if (predicateArgs != null) {
                // Combine the CJ and the additional predicate args.
                return Util.appendArrays(cjArgs, predicateArgs);
            }
        }
        return cjArgs;
    }

    private TupleConstraint buildConstraint(
        final EvaluatorImpl evaluator,
        final FunctionDefinition fun,
        final CrossJoinArg[] cargs, final boolean enableNativeFilter)
    {
        CrossJoinArg[] myArgs;
        if (safeToConstrainByOtherAxes(fun)) {
            myArgs = buildArgs(evaluator, cargs, enableNativeFilter);
        } else {
            myArgs = cargs;
        }
        return new NonEmptyCrossJoinConstraint(myArgs, evaluator);
    }

    private CrossJoinArg[] buildArgs(
        final EvaluatorImpl evaluator, final CrossJoinArg[] cargs, final boolean enableNativeFilter)
    {
        Set<CrossJoinArg> joinArgs =
            crossJoinArgFactory().buildConstraintFromAllAxes(evaluator, enableNativeFilter);
        joinArgs.addAll(Arrays.asList(cargs));
        return joinArgs.toArray(CrossJoinArg[]::new);
    }

    private boolean safeToConstrainByOtherAxes(final FunctionDefinition fun) {
        return !(fun instanceof NonEmptyCrossJoinFunDef);
    }

    private void alertCrossJoinNonNative(
        EvaluatorImpl evaluator,
        FunctionDefinition fun,
        String reason)
    {
        if (!(fun instanceof NonEmptyCrossJoinFunDef)) {
            // Only alert for an explicit NonEmptyCrossJoin,
            // since query authors use that to indicate that
            // they expect it to be "wicked fast"
            return;
        }
        if (!evaluator.getQuery().shouldAlertForNonNative(fun)) {
            return;
        }
        RolapUtil.alertNonNative("NonEmptyCrossJoin", reason,
            evaluator.getCube().getCatalog().getInternalConnection().getContext()
                .getConfig().alertNativeEvaluationUnsupported());
    }
}

// End RolapNativeCrossJoin.java

