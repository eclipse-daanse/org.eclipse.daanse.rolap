/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2004-2005 TONBELLER AG
 * Copyright (C) 2005-2005 Julian Hyde
 * Copyright (C) 2005-2017 Hitachi Vantara and others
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

import java.util.Map;
import java.util.Set;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.fun.VanishesWithFacts;
import org.eclipse.daanse.rolap.common.binding.StarMeasureGroupBinding;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.constraint.MemberConstraintWriter;
import org.eclipse.daanse.olap.api.element.Member;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.evaluator.NativeEvaluator;
import org.eclipse.daanse.olap.api.function.FunctionDefinition;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.query.component.MemberExpression;
import org.eclipse.daanse.olap.api.query.component.Literal;
import org.eclipse.daanse.olap.api.query.component.NumericLiteral;
import org.eclipse.daanse.olap.api.query.component.ResolvedFunCall;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.api.sql.SortingDirection;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.rolap.aggregator.DistinctCountAggregator;
import org.eclipse.daanse.rolap.aggregator.SqlNodeAggregator;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.aggmatcher.AggStar;
import org.eclipse.daanse.rolap.common.sql.ConstraintContribution;
import org.eclipse.daanse.rolap.common.sql.ContributionResult;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.DescendantsCrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.MemberListCrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.SqlQueryCapabilities;
import org.eclipse.daanse.rolap.common.sqlbuild.JoinPlanner;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.util.SqlExpressionResolver;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.sql.statement.api.Expressions;
import org.eclipse.daanse.sql.statement.api.Predicates;
import org.eclipse.daanse.sql.statement.api.expression.SqlExpression;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArgFactory;

/**
 * Computes a TopCount in SQL.
 *
 * @author av
 * @since Nov 21, 2005
 */
public class RolapNativeTopCount extends RolapNativeSet {

    public RolapNativeTopCount(BooleanSupplier enableNativeTopCount, int nativeTupleCacheMaxTuples) {
        super(nativeTupleCacheMaxTuples);
        super.setEnabled(enableNativeTopCount);
    }

    public static class TopCountConstraint extends SetConstraint {
        Expression orderByExpr;
        SortingDirection sortingDirection;
        Integer topCount;

        public TopCountConstraint(
            int count,
            CrossJoinArg[] args, EvaluatorImpl evaluator,
            Expression orderByExpr, SortingDirection sortingDirection)
        {
            super(args, evaluator, true);
            this.orderByExpr = orderByExpr;
            this.sortingDirection = sortingDirection;
            this.topCount = count;
        }

        /**
         * If the orderByExpr is not present than we're dealing with
         * the 2 arg form of TC.  The 2 arg form cannot be evaluated
         * with a join to the fact.  Because of this, it's only valid
         * to apply a native constraint for the 2 arg form if a single CJ
         * arg is in place.  Otherwise we'd need to join the dims together
         * via the fact table, which could eliminate tuples that should
         * be returned.
         */
        protected boolean isValid() {
            if (orderByExpr == null) {
                return args.length == 1
                    && canApplyCrossJoinArgConstraint(args[0]);
            }
            return true;
        }

        /**
         * {@inheritDoc}
         *
         * TopCount needs to join the fact table if a top count expression
         * is present (i.e. orderByExpr).  If not present than the results of
         * TC should be the natural ordering of the set in the first argument,
         * which cannot use a join to the fact table without potentially
         * eliminating empty tuples.
         */
        @Override
		public boolean isJoinRequired() {
            return orderByExpr != null;
        }

        @Override
        public boolean supportsAggTables() {
            // We can only safely use agg tables if we can limit
            // results to those with data (i.e. if we would be
            // joining to a fact table).
            return isJoinRequired();
        }

        /**
         * The TopCount composition runs the expanded calc gate ({@link CalcLift#LIFTED}): a
         * supported calculated member in context or slicer is expanded in place rather than
         * forcing non-native evaluation. The {@code topcount-base-context-empty} /
         * {@code topcount-candidate-base-context-empty} bails still apply to non-calc base shapes.
         */
        @Override
        public CalcLift executedCalcLift() {
            return CalcLift.LIFTED;
        }

        /**
         * Builds the TopCount's constraint contribution (context + NativeOrder), reached from the
         * base 2-arg {@code toContribution} dispatch with {@link #executedCalcLift()}. For the
         * join-required (orderByExpr present) form: the inherited {@link SetConstraint}
         * context/cross-join contribution plus a
         * {@link org.eclipse.daanse.rolap.common.sql.ConstraintContribution.NativeOrder} carrying
         * the measure projection + sort (the measure node built as {@code AbstractQuerySpec.addMeasure}
         * does — column node wrapped by the aggregator); a non-stored-measure order expression is
         * compiled through the shared {@code generateTopCountOrderByNode} channel. For the
         * natural-order (2-arg) form: {@link #naturalOrderContribution} — ONLY args[0]'s member
         * restriction, no context, no fact join. Returns {@link java.util.Optional#empty()} for a
         * composite/non-node aggregator, an unmodelled natural arg shape, or when the inherited
         * context cannot be expressed.
         */
        @Override
        protected ContributionResult toContribution(
            StarMeasureGroupBinding factGroup, AggStar aggStar, CalcLift lift) {
            return contribution(factGroup, aggStar, true, lift);
        }

        private ContributionResult contribution(
            StarMeasureGroupBinding factGroup, AggStar aggStar, boolean liftNonStoredOrder, CalcLift lift) {
            if (aggStar != null && orderByExpr != null) {
                // Agg routing: compile the order node through the agg-aware
                // generateTopCountOrderByNode channel — the stored-measure direct build below
                // projects the BASE star measure column, which is wrong on an agg read (the agg
                // fact carries the substituted measure column).
                return nonStoredOrderContribution(factGroup, aggStar, lift);
            }
            if (!(orderByExpr instanceof MemberExpression me)
                || !Star.isStored(me.getMember())
                || !(Star.of(me.getMember()).starMeasure()
                        instanceof RolapStar.Measure starMeasure)) {
                if (orderByExpr != null) {
                    if (!liftNonStoredOrder) {
                        // A measure order the builder cannot project directly (calc-measure order,
                        // non-star measure): no contribution without a NativeOrder is valid here.
                        // The lifted route (liftNonStoredOrder=true) instead compiles it via
                        // nonStoredOrderContribution.
                        throw dead("topcount-order-not-stored-measure");
                    }
                    return nonStoredOrderContribution(factGroup, aggStar, lift);
                }
                return naturalOrderContribution(factGroup);
            }
            ContributionResult base =
                super.toContribution(factGroup, aggStar, lift);
            if (!base.isSupported()) {
                return bail("topcount-base-context-empty");
            }
            SqlExpression innerNode =
                starMeasure.getExpression() == null
                    ? Expressions.star()
                    : (starMeasure.getExpression() instanceof RolapColumn
                        ? JoinPlanner.expressionFor(
                            starMeasure.getExpression())
                        : Expressions.rawVariant(
                            SqlExpressionResolver.sqlVariants(
                                starMeasure.getExpression())));
            SqlExpression measureNode =
                SqlNodeAggregator.toNodeOrNull(
                    starMeasure.getAggregator(), innerNode);
            if (measureNode == null) {
                throw dead("topcount-non-node-aggregator");
            }
            // withNativeOrder carries everything else — incl. factJoinRequired (without it the
            // mapper's same-dimension gate skips the fact join the measure ORDER BY references) and
            // the agg-join channel.
            return ContributionResult.of(
                base.contribution().withNativeOrder(
                    new ConstraintContribution.NativeOrder(
                        measureNode, sortingDirection, deduceNullability(orderByExpr))));
        }

        /**
         * The builder for a NON-stored-measure order expression: the inherited
         * {@link SetConstraint} context plus a
         * {@link org.eclipse.daanse.rolap.common.sql.ConstraintContribution.NativeOrder} whose node
         * is the order expression compiled through {@link RolapNativeSql#generateTopCountOrderByNode}.
         * Compiled on a {@link NativeSqlContext#scratch} seam (the node is self-contained; FROM side
         * effects are owned by the contribution's joinTables / factJoinRequired), mirroring the
         * {@code RolapNativeFilter} contribution. Returns {@link java.util.Optional#empty()} when the
         * inherited context is not expressible or the order compiler fails / yields no node.
         */
        private ContributionResult
            nonStoredOrderContribution(StarMeasureGroupBinding factGroup, AggStar aggStar, CalcLift lift) {
            ContributionResult base =
                super.toContribution(factGroup, aggStar, lift);
            if (!base.isSupported()) {
                return bail("topcount-candidate-base-context-empty");
            }
            SqlExpression orderByNode;
            try {
                RolapNativeSql sql = new RolapNativeSql(
                    NativeSqlContext.scratch(
                        SqlQueryCapabilities.of(
                            RelationalContext.of(getEvaluator().getCatalogReader().getContext()).getDialect())),
                    aggStar, getEvaluator(), null);
                orderByNode = sql.generateTopCountOrderByNode(orderByExpr);
            } catch (RuntimeException e) {
                return bail("topcount-candidate-order-compile-error");
            }
            if (orderByNode == null) {
                throw dead("topcount-candidate-order-null");
            }
            // withNativeOrder carries everything else — incl. factJoinRequired (without it the
            // mapper's same-dimension gate skips the fact join the order-by node references) and the
            // agg-join channel of an agg-routed base contribution (the order node above was compiled
            // agg-substituted).
            return ContributionResult.of(
                base.contribution().withNativeOrder(
                    new ConstraintContribution.NativeOrder(
                        orderByNode, sortingDirection, deduceNullability(orderByExpr))));
        }

        /**
         * The order expression compiled against the AGG columns as a
         * {@link org.eclipse.daanse.rolap.common.sql.ConstraintContribution.NativeOrder}, so an
         * aggStar collapsed level-members read carries the native measure ORDER. Uses the same
         * {@link RolapNativeSql#generateTopCountOrderByNode} channel + {@code aggStar} as
         * {@link #nonStoredOrderContribution}, for the collapsed level-members consumers that call
         * it directly. The 2-arg (no orderByExpr) form carries no measure order
         * ({@link java.util.Optional#empty()}).
         */
        @Override
        public Optional<ConstraintContribution.NativeOrder>
            levelMembersAggOrder( AggStar aggStar ) {
          if ( orderByExpr == null ) {
            return Optional.empty();
          }
          try {
            RolapNativeSql sql = new RolapNativeSql(
                NativeSqlContext.scratch( SqlQueryCapabilities.of(
                    RelationalContext.of(getEvaluator().getCatalogReader().getContext()).getDialect() ) ),
                aggStar, getEvaluator(), null );
            SqlExpression node =
                sql.generateTopCountOrderByNode( orderByExpr );
            if ( node == null ) {
              return Optional.empty();
            }
            return Optional.of(
                new ConstraintContribution.NativeOrder(
                    node, sortingDirection, deduceNullability( orderByExpr ) ) );
          } catch ( RuntimeException e ) {
            return Optional.empty();
          }
        }

        /**
         * The natural-order (2-arg, no orderByExpr) contribution, which applies ONLY args[0]'s
         * member constraint: no inherited context, no fact join (a fact join would eliminate empty
         * tuples the natural ordering must keep). The result is a plain dimension {@code WHERE}
         * (e.g. {@code store_country = 'USA'}) on the target level's own FROM, so no join tables and
         * no {@code factJoinRequired} are reported. Arg shapes without a single-ColumnPredicate
         * member restriction return {@link java.util.Optional#empty()}.
         */
        private ContributionResult
            naturalOrderContribution(StarMeasureGroupBinding factGroup) {
            if (args.length != 1) {
                // The non-join branch applies no constraint at all for multi-arg sets (isValid()
                // rejects them before evaluator creation) — mirror "adds nothing".
                return ContributionResult.of(
                    ConstraintContribution.EMPTY);
            }
            CrossJoinArg arg = args[0];
            // The member set + flags applied per arg type (same modelling as the SetConstraint
            // contribution loop).
            List<Member> argMembers;
            boolean argRestrict;
            boolean argExclude;
            if (arg instanceof MemberListCrossJoinArg mlArg) {
                argMembers = mlArg.getMembers();
                argRestrict = mlArg.isRestrictMemberTypes();
                argExclude = mlArg.isExclude();
            } else if (arg instanceof DescendantsCrossJoinArg) {
                argMembers = arg.getMembers(); // [member] (or null when the arg has no member)
                argRestrict = true;
                argExclude = false;
            } else {
                throw dead("topcount-natural-arg-shape");
            }
            if (argMembers == null) {
                // The arg constrains nothing -> the plain level-members query.
                return ContributionResult.of(
                    ConstraintContribution.EMPTY);
            }
            if (argMembers.isEmpty()
                || argMembers.stream().anyMatch(Member::isNull)) {
                // Empty set / NULL member: the member constraint degenerates to an always-false
                // "(1 = 0)" conjunct, which the builder has no table-less form for.
                throw dead("topcount-natural-arg-degenerate");
            }
            Optional<ConstraintContribution.ColumnPredicate> argCp =
                MemberConstraintWriter.memberConstraintContribution(
                    factGroup, argMembers, argRestrict, argExclude);
            if (argCp.isEmpty()) {
                if (argMembers.stream().allMatch(Member::isAll)) {
                    // An all-member set restricts nothing on this no-join path.
                    return ContributionResult.of(
                        ConstraintContribution.EMPTY);
                }
                throw dead("topcount-natural-arg-inexpressible");
            }
            // WHERE only: the predicate's columns live on the target level's own hierarchy FROM, so
            // no join tables are reported (reporting the arg's star table would force the fact join).
            // Single-operand And wrap: the member-set conjunct is one parenthesised group and must
            // sit one level below the mapper's top-level And split.
            return ContributionResult.of(new ConstraintContribution(
                Optional.of(Predicates.and(
                    List.of(argCp.get().predicate()))), List.of()));
        }

        private boolean deduceNullability(Expression expr) {
            if (!(expr instanceof MemberExpression memberExpr)) {
                return true;
            }
            if (!Star.isStored(memberExpr.getMember())) {
                return true;
            }
            return Star.of(memberExpr.getMember()).aggregator() != DistinctCountAggregator.INSTANCE;
        }

        @Override
		public Object getCacheKey() {
            List<Object> key = new ArrayList<>();
            key.add(super.getCacheKey());
            // Note: need to use string in order for caching to work
            if (orderByExpr != null) {
                key.add(orderByExpr.toString());
            }
            key.add(sortingDirection);
            key.add(topCount);
            key.add(this.getEvaluator().isNonEmpty());

            if (this.getEvaluator() instanceof EvaluatorImpl) {
                key.add(
                    this.getEvaluator()
                        .getSlicerMembers());
            }
            return key;
        }
    }

    @Override
	protected boolean restrictMemberTypes() {
        return true;
    }

    /** Whether an expression is a literal, or an operator or function over literals only. */
    static boolean isConstant(Expression expression) {
        if (expression instanceof Literal) {
            return true;
        }
        if (expression instanceof ResolvedFunCall call && call.getArgs().length > 0) {
            for (Expression argument : call.getArgs()) {
                if (!isConstant(argument)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    @Override
    public
	NativeEvaluator createEvaluator(
        EvaluatorImpl evaluator,
        FunctionDefinition fun,
        Expression[] args, boolean enableNativeFilter )
    {
        if (!isEnabled() || !isValidContext(evaluator)) {
            return null;
        }

        // is this "TopCount(<set>, <count>, [<numeric expr>])"
        SortingDirection sortingDirection;
        String funName = fun.getFunctionMetaData().operationAtom().name();
        if ("TopCount".equalsIgnoreCase(funName)) {
            sortingDirection = SortingDirection.DESC;
        } else if ("BottomCount".equalsIgnoreCase(funName)) {
            // BottomCount is never native: ascending order sorts
            // empty-measure members FIRST (null is smallest), so the calc
            // result can contain them — even under NON EMPTY, which filters
            // AFTER the count — while the native fact join can only rank
            // members that have fact rows.
            return null;
        } else {
            return null;
        }
        if (args.length < 2 || args.length > 3) {
            return null;
        }

        // extract the set expression
        List<CrossJoinArg[]> allArgs =
            crossJoinArgFactory().checkCrossJoinArg(evaluator, args[0], enableNativeFilter);

        // checkCrossJoinArg returns a list of CrossJoinArg arrays.  The first
        // array is the CrossJoin dimensions.  The second array, if any,
        // contains additional constraints on the dimensions. If either the list
        // or the first array is null, then native cross join is not feasible.
        if (allArgs == null || allArgs.isEmpty() || allArgs.getFirst() == null) {
            alertNonNativeTopCount(
                "Set in 1st argument does not support native eval.",
                evaluator.getCatalogReader().getContext().getConfig().alertNativeEvaluationUnsupported());
            return null;
        }

        CrossJoinArg[] cjArgs = allArgs.getFirst();
        if (CrossJoinArgFactory.onlyAllMembers(cjArgs)) {
            // the all member alone has no column to rank by; the interpreter gives it
            return null;
        }
        for (CrossJoinArg arg : cjArgs) {
            if (arg.getLevel() != null && arg.getLevel().getHierarchy().isRagged()) {
                // a ragged hierarchy places a row on a member of another level or under a hidden one: the read of n
                // rows gave fewer than n members (Geography of Sales Ragged lost Seattle)
                return null;
            }
        }
        if (isPreferInterpreter(cjArgs, false)) {
            alertNonNativeTopCount(
                "One or more args prefer non-native.",
                evaluator.getCatalogReader().getContext().getConfig().alertNativeEvaluationUnsupported());
            return null;
        }

		int count = 0;
		// extract count
		if ((args[1] instanceof NumericLiteral numericLiteral)) {
			count = numericLiteral.getIntValue();
		} else {
			alertNonNativeTopCount("TopCount value cannot be determined.",
                evaluator.getCatalogReader().getContext().getConfig().alertNativeEvaluationUnsupported());
			return null;
		}

        // extract "order by" expression
        CatalogReader schemaReader = evaluator.getCatalogReader();

        Context context=schemaReader.getContext();
        // generate the ORDER BY Clause
        // Need to generate top count order by to determine whether
        // or not it can be created. The top count
        // could change to use an aggregate table later in evaulation
        // Scratch context: this RolapNativeSql only generates the order-by node to test
        // convertibility; the node is discarded (the real ORDER BY / SELECT is regenerated in
        // TopCountConstraint.toContribution).
        RolapNativeSql sql =
            new RolapNativeSql(
                NativeSqlContext.scratch(SqlQueryCapabilities.of(RelationalContext.of(context).getDialect())),
                null, evaluator, null);
        Expression orderByExpr = null;
        if (args.length == 3) {
            orderByExpr = args[2];
            if (isConstant(orderByExpr)) {
                // a constant orders nothing: every member ties and the set keeps its order (SSAS, the interpreter);
                // read natively a number went behind ORDER BY, where SQL takes it for the position of a column
                return null;
            }
            if (!VanishesWithFacts.ofExpression(orderByExpr)) {
                // the order may have a value at a member without facts -- 0 - [Store Sales] is nought there, 10000 /
                // [Store Cost] infinite, a measure AS 100 a hundred, an IIf either branch -- where SQL, joined to the
                // facts, has no row or a NULL that sorts last
                return null;
            }
            if (sql.generateTopCountOrderByNode(args[2]) == null) {
                alertNonNativeTopCount(
                    "Cannot convert order by expression to SQL.",
                    evaluator.getCatalogReader().getContext().getConfig().alertNativeEvaluationUnsupported());
                return null;
            }
        }

        String rows = rowContextKeepsFromNative(evaluator, cjArgs);
        if (rows == null) {
            rows = completionKeepsFromNative(evaluator, cjArgs);
        }
        if (rows != null) {
            return null;
        }
        final int savepoint = evaluator.savepoint();
        try {
            overrideContext(evaluator, cjArgs, sql.getStoredMeasure());

            CrossJoinArg[] predicateArgs = null;
            if (allArgs.size() == 2) {
                predicateArgs = allArgs.get(1);
            }

            CrossJoinArg[] combinedArgs;
            if (predicateArgs != null) {
                // Combined the CJ and the additional predicate args
                // to form the TupleConstraint.
                combinedArgs =
                    Util.appendArrays(cjArgs, predicateArgs);
            } else {
                combinedArgs = cjArgs;
            }
            TopCountConstraint constraint =
                new TopCountConstraint(
                    count, combinedArgs, evaluator, orderByExpr, sortingDirection);
            if (!constraint.isValid()) {
                alertNonNativeTopCount(
                    "Constraint constructed cannot be used for native eval.",
                    evaluator.getCatalogReader().getContext().getConfig().alertNativeEvaluationUnsupported());
                return null;
            }
            LOGGER.debug("using native topcount");
            SetEvaluator sev =
                new SetEvaluator(cjArgs, schemaReader, constraint);
            sev.setMaxRows(count);
            sev.setHierarchizeResult(false);
            sev.setCompleteWithNullValues(!evaluator.isNonEmpty());
            return sev;
        } finally {
            evaluator.restore(savepoint);
        }
    }

    /**
     * Why the members TopCount completes its count with keep it from going native, or null. The ranked members are read
     * with the context written onto the argument's table, so a sister hierarchy over the same rows narrows them; the
     * members that complete the count (empty ones, {@code setCompleteWithNullValues}) are read without it, so under a
     * sister in the row context (auto-exists) they are years the axis does not hold: Tail picked one, the axis dropped it
     * ([Time].[Weekly] beside [Time].[Time]). The interpreter narrows the level first.
     */
    static String completionKeepsFromNative(Evaluator evaluator,
            CrossJoinArg[] cargs) {
        if (!evaluator.narrowsByRows()) {
            return null;
        }
        Map<Dimension, Set<List<Member>>> context =
                evaluator.rowContext();
        if (context.isEmpty()) {
            return null;
        }
        for (CrossJoinArg carg : cargs) {
            Level level = carg.getLevel();
            if (level == null) {
                continue;
            }
            Set<List<Member>> alternatives = context.get(level.getHierarchy().getDimension());
            if (alternatives == null) {
                continue;
            }
            for (List<Member> alternative : alternatives) {
                for (Member member : alternative) {
                    if (!member.getHierarchy().equals(level.getHierarchy())) {
                        return member.getHierarchy().getUniqueName() + " narrows the members that complete the count of "
                                + level.getUniqueName();
                    }
                }
            }
        }
        return null;
    }

    private void alertNonNativeTopCount(String msg, String alertNativeEvaluationUnsupported) {
        RolapUtil.alertNonNative("TopCount", msg, alertNativeEvaluationUnsupported);
    }

    // package-local visibility for testing purposes
    public boolean isValidContext(EvaluatorImpl evaluator) {
        return TopCountConstraint.isValidContext(
            evaluator, restrictMemberTypes());
    }
}
