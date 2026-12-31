/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2004-2005 TONBELLER AG
 * Copyright (C) 2005-2005 Julian Hyde
 * Copyright (C) 2005-2017 Hitachi Vantara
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

import org.eclipse.daanse.rolap.common.binding.StarMeasureGroupBinding;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.evaluator.NativeEvaluator;
import org.eclipse.daanse.olap.api.function.FunctionDefinition;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.query.component.FunctionCall;
import org.eclipse.daanse.olap.api.query.component.NumericLiteral;
import org.eclipse.daanse.olap.api.query.component.MemberExpression;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.fun.VanishesWithFacts;
import org.eclipse.daanse.olap.query.component.MdxVisitorImpl;
import org.eclipse.daanse.rolap.common.aggmatcher.AggStar;
import org.eclipse.daanse.rolap.common.constraint.CalculatedMemberExpander;
import org.eclipse.daanse.rolap.common.constraint.ContextConstraintWriter;
import org.eclipse.daanse.rolap.common.constraint.SlicerAnalyzer;
import org.eclipse.daanse.rolap.common.constraint.SqlContextConstraint;
import org.eclipse.daanse.rolap.common.sql.AggPlan;
import org.eclipse.daanse.rolap.common.sql.ConstraintContribution;
import org.eclipse.daanse.rolap.common.sql.ContributionResult;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArg;
import org.eclipse.daanse.rolap.common.sql.SqlQueryCapabilities;
import org.eclipse.daanse.rolap.common.sqlbuild.AggTupleQueries;
import org.eclipse.daanse.sql.statement.api.expression.Predicate;
import org.eclipse.daanse.rolap.common.sql.CrossJoinArgFactory;

/**
 * Computes a Filter(set, condition) in SQL.
 *
 * @author av
 * @since Nov 21, 2005
 */
public class RolapNativeFilter extends RolapNativeSet {

  public RolapNativeFilter(BooleanSupplier enableNativeFilter, int nativeTupleCacheMaxTuples) {
    super( nativeTupleCacheMaxTuples );
    super.setEnabled( enableNativeFilter );
  }

  public static class FilterConstraint extends SetConstraint {
    Expression filterExpr;

    public FilterConstraint( CrossJoinArg[] args, EvaluatorImpl evaluator, Expression filterExpr ) {
      super( args, evaluator, true );
      this.filterExpr = filterExpr;
    }

    /**
     * {@inheritDoc}
     *
     *
     * Overriding isJoinRequired() for native filters because we have to force a join to the fact table if the filter
     * expression references a measure.
     */
    @Override
	public boolean isJoinRequired() {
      // Use a visitor and check all member expressions.
      // If any of them is a measure, we will have to
      // force the join to the fact table. If it is something
      // else then we don't really care. It will show up in
      // the evaluator as a non-all member and trigger the
      // join when we call RolapNativeSet.isJoinRequired().
      return readsAMeasure( filterExpr ) || ( getEvaluator().isNonEmpty() && super.isJoinRequired() );
    }

    /**
     * The filter composition runs the expanded calc gate ({@link CalcLift#LIFTED}): a supported
     * calculated member in context or slicer is expanded in place rather than forcing non-native
     * evaluation. The {@code filter-base-context-empty} bail still applies to non-calc base shapes
     * (disjoined tuples, expression failures).
     */
    @Override
    public CalcLift executedCalcLift() {
      return CalcLift.LIFTED;
    }

    /**
     * Builds the filter's constraint contribution, reached from the base 2-arg
     * {@code toContribution} dispatch with {@link #executedCalcLift()}: the filter condition is
     * compiled through {@link RolapNativeSql#generateFilterPredicate}, so every condition shape
     * that channel supports (measure comparisons, {@code IsEmpty}, {@code NOT}, parentheses,
     * {@code AND}/{@code OR} trees, arithmetic over measures, calculated-member expansion,
     * {@code Name}/{@code Caption MATCHES}) yields a predicate node carried as {@code nativeHaving}
     * on top of the inherited {@link SetConstraint} contribution. The context is composed only when
     * the filter is non-empty or the condition forces the fact join; a pure dimension filter carries
     * the HAVING alone over the plain level snowflake (no fact join, no slicer WHERE — carrying them
     * would over-restrict). A null condition predicate lets the contribution proceed without a HAVING.
     * Returns {@link java.util.Optional#empty()} when the inherited context is required but not
     * expressible, or the condition compiler fails outright.
     */
    @Override
    protected ContributionResult toContribution(
        StarMeasureGroupBinding factGroup, AggStar aggStar, CalcLift lift ) {
      Optional<Predicate> having;
      try {
        // Compile against a scratch seam: the emitted node is self-contained (columns carry their table
        // aliases; a HAVING-alias dialect resolves the SELECT alias at render time), and the FROM side
        // effects are owned by the contribution (joinTables / factJoinRequired below).
        RolapNativeSql sql = new RolapNativeSql(
            NativeSqlContext.scratch( SqlQueryCapabilities.of(
                RelationalContext.of(getEvaluator().getCatalogReader().getContext()).getDialect() ) ),
            aggStar, getEvaluator(), args[0].getLevel() );
        having = Optional.ofNullable( sql.generateFilterPredicate( filterExpr ) );
      } catch ( RuntimeException e ) {
        LOGGER.debug( "FilterConstraint condition compile failed", e );
        return bail( "filter-condition-error" );
      }
      if ( getEvaluator().isNonEmpty() || isJoinRequired() ) {
        ContributionResult base =
            super.toContribution( factGroup, aggStar, lift );
        if ( !base.isSupported() ) {
          return bail( "filter-base-context-empty" );
        }
        // withNativeHaving carries everything else — incl. factJoinRequired (dropping it would let
        // the mapper's same-dimension gate skip the fact join the measure HAVING references) and the
        // agg-join channel of an agg-routed base contribution.
        return ContributionResult.of(
            base.contribution().withNativeHaving( having ) );
      }
      // No context: the condition HAVING over the level-members snowflake, kept to the members the args name -- they
      // are the set the filter runs over, not context. Left out with the context,
      // Filter(CrossJoin({[Store2].[USA].Children}, ..)) returned the states of another country whose names matched.
      // Under an agg routing the HAVING above was compiled agg-substituted (RolapNativeSql + aggStar), and the plan
      // stays PRESENT with the args' predicates only, never absent.
      ConstraintContribution noContext =
          ConstraintContribution.EMPTY;
      if ( aggStar != null ) {
        noContext = noContext.withAggPlan( new AggPlan(
            aggStar, List.of() ) );
      }
      ContributionResult args = withArgConstraints( noContext, factGroup, aggStar );
      if ( !args.isSupported() ) {
        return args;
      }
      return ContributionResult.of(
          args.contribution().withNativeHaving( having ) );
    }

    /**
     * The aggStar collapsed level-members WHERE gate (see {@code SetConstraint}): the inherited
     * context/args apply ONLY when the filter is non-empty or the condition forces the fact join;
     * otherwise the WHERE is genuinely empty (UNCONSTRAINED, the filter condition rides
     * {@link #levelMembersAggHaving} instead).
     */
    @Override
    public SqlContextConstraint.AggWhereResult
        levelMembersAggWhereCandidateState( AggStar aggStar ) {
      if ( !( getEvaluator().isNonEmpty() || isJoinRequired() ) ) {
        // no context; an arg that restricts the set is not reproduced on this collapsed shape: the reference reads it
        for ( CrossJoinArg arg : args ) {
          List<Member> members =
              canApplyCrossJoinArgConstraint( arg ) ? arg.getMembers() : null;
          if ( members != null && !members.stream().allMatch( Member::isAll ) ) {
            return SqlContextConstraint.AggWhereResult.BAIL;
          }
        }
        return SqlContextConstraint
            .AggWhereResult.UNCONSTRAINED;
      }
      return super.levelMembersAggWhereCandidateState( aggStar );
    }

    /**
     * The filter condition compiled against the AGG columns, so an aggStar collapsed level-members
     * read carries the native HAVING. Uses the same {@link RolapNativeSql#generateFilterPredicate}
     * channel + {@code aggStar} as {@link #toContribution}, for the collapsed level-members consumers
     * that call it directly. A null condition predicate yields {@link java.util.Optional#empty()}.
     */
    @Override
    public Optional<Predicate>
        levelMembersAggHaving( AggStar aggStar ) {
      return levelMembersAggHavingWithJoins( aggStar ).having();
    }

    /**
     * As {@link #levelMembersAggHaving}, but compiled through a COLLECTING scratch context
     * ({@link NativeSqlContext#scratchCollecting}) so the compile's {@code addToFrom} side effects
     * — the filter-referenced dimension table's snowflake subset joined into the FROM whenever the
     * Caption/Name source does not resolve to an agg column — are returned alongside the predicate
     * for the agg mapper to replay. The predicate node is identical to the plain scratch compile's.
     * A failed compile yields the empty pair.
     */
    @Override
    public SqlContextConstraint.AggHaving
        levelMembersAggHavingWithJoins( AggStar aggStar ) {
      final List<AggTupleQueries.HavingJoin> joins =
          new ArrayList<>();
      try {
        RolapNativeSql sql = new RolapNativeSql(
            NativeSqlContext.scratchCollecting(
                SqlQueryCapabilities.of(
                    RelationalContext.of(getEvaluator().getCatalogReader().getContext()).getDialect() ),
                ( hierarchy, expression ) -> joins.add(
                    new AggTupleQueries.HavingJoin(
                        hierarchy, expression ) ) ),
            aggStar, getEvaluator(), args[0].getLevel() );
        return new SqlContextConstraint.AggHaving(
            Optional.ofNullable( sql.generateFilterPredicate( filterExpr ) ),
            List.copyOf( joins ) );
      } catch ( RuntimeException e ) {
        LOGGER.debug( "FilterConstraint agg HAVING compile failed", e );
        return new SqlContextConstraint.AggHaving(
            Optional.empty(), List.of() );
      }
    }

    /**
     * Whether this filter can be evaluated natively: it can, unless a member or
     * context IN list would exceed what the dialect accepts.
     *
     * <p>
     * The limit is skipped entirely on a dialect that reports unlimited value
     * lists. Otherwise three member-list sources are measured against
     * {@code maxConstraints}: each applicable cross-join argument, the per-column
     * slicer member sets, and the role-access member lists. Any of them over the
     * limit makes this false.
     * </p>
     *
     * <p>
     * The judgement is deliberately conservative: an oversized list falls back to
     * non-native evaluation even in the cases where it could still have been
     * expressed. That is always correct and at most slower.
     * </p>
     */
    public boolean isSupported( Context<?> context ) {
      if ( SqlQueryCapabilities.of( RelationalContext.of(context).getDialect() ).unlimitedValueList() ) {
        // The single limit producer cannot fire on an unlimited-value-list dialect.
        return true;
      }
      if ( !( getEvaluator().isNonEmpty() || isJoinRequired() ) ) {
        // Only the HAVING condition applies here — no member/context IN lists.
        return true;
      }
      final int maxConstraints = getEvaluator().getQuery().getConnection().getContext().getConfig().maxConstraints();
      for ( CrossJoinArg arg : args ) {
        if ( canApplyCrossJoinArgConstraint( arg ) ) {
          List<Member> argMembers = arg.getMembers();
          if ( argMembers != null && argMembers.size() > maxConstraints ) {
            return false;
          }
        }
      }
      EvaluatorImpl evaluator = getEvaluator();
      for ( Set<Member> slicerSet : SlicerAnalyzer.getSlicerMemberMap( evaluator ).values() ) {
        if ( slicerSet.size() > maxConstraints ) {
          return false;
        }
      }
      for ( List<Member> roleMembers : ContextConstraintWriter.getRoleConstraintMembers(
          evaluator.getCatalogReader(), evaluator.getMembers() ).values() ) {
        if ( roleMembers.size() > maxConstraints ) {
          return false;
        }
      }
      return true;
    }

    @Override
	public Object getCacheKey() {
      List<Object> key = new ArrayList<>();
      key.add( super.getCacheKey() );
      // Note required to use string in order for caching to work
      if ( filterExpr != null ) {
        key.add( filterExpr.toString() );
      }
      key.add( getEvaluator().isNonEmpty() );

      if ( this.getEvaluator() instanceof EvaluatorImpl ) {
        key.add( this.getEvaluator().getSlicerMembers() );
      }

      return key;
    }
  }

  @Override
protected boolean restrictMemberTypes() {
    return true;
  }

  private enum EmptyVerdict {
    TRUE, FALSE, UNKNOWN;

    EmptyVerdict not() {
      return switch (this) {
      case TRUE -> FALSE;
      case FALSE -> TRUE;
      default -> UNKNOWN;
      };
    }
  }

  /** Whether the filter condition names a measure: only then does the native SQL join the fact table. */
  static boolean readsAMeasure( Expression filterExpr ) {
    final AtomicBoolean measure = new AtomicBoolean( false );
    filterExpr.accept( new MdxVisitorImpl() {
      @Override
      public Object visitMemberExpression( MemberExpression memberExpr ) {
        if ( memberExpr.getMember().isMeasure() ) {
          measure.set( true );
          return null;
        }
        return super.visitMemberExpression( memberExpr );
      }
    } );
    return measure.get();
  }

  /**
   * What the condition evaluates to for a member whose measure cells are all
   * empty. An empty cell compares as nought (SSAS; the comparison calcs do the
   * same), so a comparison is decided by the values its operands have on an
   * empty cell: {@code [m] > 0} is false there, {@code [m] < 50000} and
   * {@code [m] >= 0} are true. IsEmpty is TRUE, NOT/AND/OR follow Kleene logic;
   * anything unrecognized is UNKNOWN and treated as potentially true by the
   * caller.
   */
  private static EmptyVerdict conditionMayAcceptEmpty( Expression exp, Set<Hierarchy> filtered ) {
    if ( !( exp instanceof FunctionCall call ) ) {
      return EmptyVerdict.UNKNOWN;
    }
    String name = call.getOperationAtom().name();
    Expression[] callArgs = call.getArgs();
    switch ( name ) {
    case "()":
      return callArgs.length == 1 ? conditionMayAcceptEmpty( callArgs[0], filtered ) : EmptyVerdict.UNKNOWN;
    case "NOT":
      return conditionMayAcceptEmpty( callArgs[0], filtered ).not();
    case "AND": {
      EmptyVerdict l = conditionMayAcceptEmpty( callArgs[0], filtered );
      EmptyVerdict r = conditionMayAcceptEmpty( callArgs[1], filtered );
      if ( l == EmptyVerdict.FALSE || r == EmptyVerdict.FALSE ) {
        return EmptyVerdict.FALSE;
      }
      return l == EmptyVerdict.TRUE && r == EmptyVerdict.TRUE ? EmptyVerdict.TRUE : EmptyVerdict.UNKNOWN;
    }
    case "OR": {
      EmptyVerdict l = conditionMayAcceptEmpty( callArgs[0], filtered );
      EmptyVerdict r = conditionMayAcceptEmpty( callArgs[1], filtered );
      if ( l == EmptyVerdict.TRUE || r == EmptyVerdict.TRUE ) {
        return EmptyVerdict.TRUE;
      }
      return l == EmptyVerdict.FALSE && r == EmptyVerdict.FALSE ? EmptyVerdict.FALSE : EmptyVerdict.UNKNOWN;
    }
    case "IsEmpty": {
      // IsEmpty(1) is false everywhere; IsEmpty([m]) holds where m vanishes with the facts
      OnEmpty argument = callArgs.length == 1 ? onEmpty( callArgs[0], filtered ) : null;
      if ( argument == null ) {
        return EmptyVerdict.UNKNOWN;
      }
      return argument.empty() ? EmptyVerdict.TRUE : EmptyVerdict.FALSE;
    }
    case ">", "<", ">=", "<=", "=", "<>": {
      if ( callArgs.length != 2 ) {
        return EmptyVerdict.UNKNOWN;
      }
      OnEmpty left = onEmpty( callArgs[0], filtered );
      OnEmpty right = onEmpty( callArgs[1], filtered );
      if ( left == null || right == null || !( left.empty() || right.empty() ) ) {
        // an operand of unknown value, or no operand reading a cell: the comparison is no question of empty cells
        return EmptyVerdict.UNKNOWN;
      }
      double a = left.compared();
      double b = right.compared();
      boolean holds = switch ( name ) {
      case ">" -> a > b;
      case "<" -> a < b;
      case ">=" -> a >= b;
      case "<=" -> a <= b;
      case "=" -> a == b;
      default -> a != b;
      };
      return holds ? EmptyVerdict.TRUE : EmptyVerdict.FALSE;
    }
    default:
      return EmptyVerdict.UNKNOWN;
    }
  }

  /** The hierarchies whose members the filter reads. */
  private static Set<Hierarchy> filteredHierarchies( CrossJoinArg[] cjArgs ) {
    Set<Hierarchy> hierarchies = new HashSet<>();
    for ( CrossJoinArg arg : cjArgs ) {
      if ( arg.getLevel() != null ) {
        hierarchies.add( arg.getLevel().getHierarchy() );
      }
    }
    return hierarchies;
  }

  /** The value of a numeric operand on a member without facts: empty, or a number. */
  private record OnEmpty( boolean empty, double value ) {

    /** What a comparison sees: an empty cell is nought. */
    double compared() {
      return empty ? 0.0 : value;
    }
  }

  /**
   * The value an operand has where the member's measure cells are empty, or null when it cannot be told from the
   * formula: a number literal is itself; a measure is empty when it vanishes with the facts
   * ({@link VanishesWithFacts}); {@code -x} and {@code (x)} follow x; {@code x * y} is
   * empty when a factor is, {@code x / y} when the numerator is; {@code x + y}, {@code x - y} are empty when both are,
   * an empty one beside a number counts as nought. A tuple of fixed members is empty with its measure when it fixes
   * none of the filtered hierarchies (it reads the cell of the filtered member there).
   */
  private static OnEmpty onEmpty( Expression exp, Set<Hierarchy> filtered ) {
    if ( exp instanceof NumericLiteral literal ) {
      return literal.getValue() == null ? null : new OnEmpty( false, literal.getValue().doubleValue() );
    }
    if ( exp instanceof MemberExpression memberExpr ) {
      Member member = memberExpr.getMember();
      return member.isMeasure() && VanishesWithFacts.of( member )
          ? new OnEmpty( true, 0.0 ) : null;
    }
    if ( !( exp instanceof FunctionCall call ) ) {
      return null;
    }
    Expression[] callArgs = call.getArgs();
    String name = call.getOperationAtom().name();
    if ( callArgs.length == 1 && ( "()".equals( name ) || "-".equals( name ) ) ) {
      OnEmpty inner = onEmpty( callArgs[0], filtered );
      return inner == null || "()".equals( name ) || inner.empty() ? inner : new OnEmpty( false, -inner.value() );
    }
    if ( "()".equals( name ) && callArgs.length > 1 ) {
      boolean vanishes = false;
      for ( Expression element : callArgs ) {
        if ( !( element instanceof MemberExpression memberExpr ) ) {
          return null;
        }
        Member member = memberExpr.getMember();
        if ( member.isMeasure() ) {
          if ( !VanishesWithFacts.of( member ) ) {
            return null;
          }
          vanishes = true;
        } else if ( filtered.contains( member.getHierarchy() ) ) {
          return null;
        }
      }
      return vanishes ? new OnEmpty( true, 0.0 ) : null;
    }
    if ( callArgs.length != 2 ) {
      return null;
    }
    OnEmpty a = onEmpty( callArgs[0], filtered );
    OnEmpty b = onEmpty( callArgs[1], filtered );
    if ( a == null || b == null ) {
      return null;
    }
    return switch ( name ) {
    case "*" -> a.empty() || b.empty() ? new OnEmpty( true, 0.0 ) : new OnEmpty( false, a.value() * b.value() );
    // a number over an empty denominator is infinite, with the sign of the number (DivideCalc): 0 / empty is +INF
    // there, where 0.0 / 0.0 is NaN and failed every comparison
    case "/" -> a.empty() ? new OnEmpty( true, 0.0 )
        : b.empty() ? new OnEmpty( false, Math.copySign( Double.POSITIVE_INFINITY, a.value() ) )
        : new OnEmpty( false, a.value() / b.value() );
    case "+" -> a.empty() && b.empty() ? new OnEmpty( true, 0.0 ) : new OnEmpty( false, a.compared() + b.compared() );
    case "-" -> a.empty() && b.empty() ? new OnEmpty( true, 0.0 ) : new OnEmpty( false, a.compared() - b.compared() );
    default -> null;
    };
  }

  @Override
protected NativeEvaluator createEvaluator( EvaluatorImpl evaluator, FunctionDefinition fun, Expression[] args, final boolean enableNativeFilter ) {
    if ( !isEnabled() ) {
      return null;
    }
    if ( !FilterConstraint.isValidContext( evaluator, restrictMemberTypes() ) ) {
      return null;
    }
    // is this "Filter(<set>, <numeric expr>)"
    String funName = fun.getFunctionMetaData().operationAtom().name();
    if ( !"Filter".equalsIgnoreCase( funName ) ) {
      return null;
    }

    if ( args.length != 2 ) {
      return null;
    }

    // extract the set expression
    List<CrossJoinArg[]> allArgs = crossJoinArgFactory().checkCrossJoinArg( evaluator, args[0], enableNativeFilter );

    // checkCrossJoinArg returns a list of CrossJoinArg arrays. The first
    // array is the CrossJoin dimensions. The second array, if any,
    // contains additional constraints on the dimensions. If either the
    // list or the first array is null, then native cross join is not
    // feasible.
    if ( allArgs == null || allArgs.isEmpty() || allArgs.get( 0 ) == null ) {
      return null;
    }

    CrossJoinArg[] cjArgs = allArgs.get( 0 );
    if ( CrossJoinArgFactory.onlyAllMembers( cjArgs ) ) {
      // the all member alone has no column to filter: read natively it selected none; the interpreter gives it
      return null;
    }
    if ( isPreferInterpreter( cjArgs, false ) ) {
      return null;
    }

    // extract "order by" expression
    CatalogReader schemaReader = evaluator.getCatalogReader();
    Context<?> context = schemaReader.getContext();
    // generate the WHERE condition
    // Need to generate where condition here to determine whether
    // or not the filter condition can be created. The filter
    // condition could change to use an aggregate table later in evaluation
    // Scratch context: this RolapNativeSql only generates the filter-condition node to test
    // convertibility; the node is discarded (the real HAVING is regenerated in
    // FilterConstraint.toContribution).
    RolapNativeSql sql = new RolapNativeSql(
        NativeSqlContext.scratch( SqlQueryCapabilities.of( RelationalContext.of(context).getDialect() ) ),
        null, evaluator, cjArgs[0].getLevel() );
    final Expression filterExpr = args[1];
    if ( sql.generateFilterPredicate( filterExpr ) == null ) {
      return null;
    }
    if ( !evaluator.isNonEmpty() && readsAMeasure( filterExpr )
      && conditionMayAcceptEmpty( filterExpr, filteredHierarchies( cjArgs ) ) != EmptyVerdict.FALSE ) {
      // A condition that names a measure makes the native SQL inner-join the fact table, so members WITHOUT fact rows
      // never appear -- correct only when the condition is false for an empty cell (an empty cell compares as nought:
      // [m] > 0 is false there, [m] < 50000 true). A condition that can be true on empty (IsEmpty, negations over
      // comparisons) stays on the calc engine unless NON EMPTY drops those members anyway. A condition over member
      // properties alone (Caption MATCHES) joins no fact (isJoinRequired) and reads every member of the dimension
      // table.
      return null;
    }

    // Check to see if evaluator contains a calculated member that can't be
    // expanded. This is necessary due to the SqlConstraintsUtils.
    // addContextConstraint()
    // method which gets called when generating the native SQL.
    if ( CalculatedMemberExpander.containsCalculatedMember( Arrays.asList( evaluator.getNonAllMembers() ), true ) ) {
      return null;
    }

    String rows = rowContextKeepsFromNative( evaluator, cjArgs );
    if ( rows != null ) {
      return null;
    }
    final int savepoint = evaluator.savepoint();
    try {
      overrideContext( evaluator, cjArgs, sql.getStoredMeasure() );

      // no need to have any context if there is no measure, we are doing
      // a filter only on the current dimension. This prevents
      // SqlContextConstraint from expanding unnecessary calculated
      // members on the
      // slicer calling expandSupportedCalculatedMembers
      if ( !evaluator.isNonEmpty() && sql.getStoredMeasure() == null ) {
        // No need to have anything on the context
        for ( Member m : evaluator.getMembers() ) {
          evaluator.setContext( m.getLevel().getHierarchy().getDefaultMember() );
        }
      }
      // Now construct the TupleConstraint that contains both the CJ
      // dimensions and the additional filter on them.
      CrossJoinArg[] combinedArgs = cjArgs;
      if ( allArgs.size() == 2 ) {
        CrossJoinArg[] predicateArgs = allArgs.get( 1 );
        if ( predicateArgs != null ) {
          // Combined the CJ and the additional predicate args.
          combinedArgs = Util.appendArrays( cjArgs, predicateArgs );
        }
      }

      FilterConstraint constraint = new FilterConstraint( combinedArgs, evaluator, filterExpr );

      if ( !constraint.isSupported( context ) ) {
        return null;
      }

      LOGGER.debug( "using native filter" );
      return new SetEvaluator( cjArgs, schemaReader, constraint );
    } finally {
      evaluator.restore( savepoint );
    }
  }
}
