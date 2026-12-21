/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2004-2005 TONBELLER AG
 * Copyright (C) 2005-2005 Julian Hyde
 * Copyright (C) 2005-2020 Hitachi Vantara and others
 * Copyright (C) 2021 Sergei Semenkov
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

package org.eclipse.daanse.rolap.common.constraint;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.eclipse.daanse.olap.api.calc.tuple.TupleIterable;
import org.eclipse.daanse.olap.api.calc.tuple.TupleList;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.query.component.Literal;
import org.eclipse.daanse.olap.api.query.component.MemberExpression;
import org.eclipse.daanse.olap.api.query.component.ResolvedFunCall;
import org.eclipse.daanse.olap.api.query.component.SymbolLiteral;
import org.eclipse.daanse.olap.calc.base.type.tuplebase.TupleCollections;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.function.def.set.SetFunDef;
import org.eclipse.daanse.olap.function.def.aggregate.AggregateFunDef;
import org.eclipse.daanse.olap.function.def.parentheses.ParenthesesFunDef;
import org.eclipse.daanse.olap.query.component.ResolvedFunCallImpl;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.olap.evaluator.CompoundSlicerMember;
import org.eclipse.daanse.rolap.common.util.FilteredIterableList;

/**
 * Expands supported calculated members (Aggregate, "+", parentheses, member expressions) into the
 * plain members and tuple lists a SQL constraint can be generated from, and removes calculated and
 * default members from constraint member sets.
 *
 * @author av
 * @since Nov 21, 2005
 */
public class CalculatedMemberExpander {

  /** The calculated members whose sets this thread is evaluating to expand them. */
  private static final ThreadLocal<Set<Member>> EXPANDING = ThreadLocal.withInitial( HashSet::new );

    /** Utility class */
  private CalculatedMemberExpander() {
  }

  /**
   * Whether a calculated slicer member aggregates the empty set ({@code Aggregate({})},
   * {@code Aggregate(Except({[All]}, {[All]}))}): every cell under it is empty, and its expansion leaves no member, so a
   * read that took the expansion went over all the facts. Only a set of member literals is evaluated here: the sets of
   * Analyzer's slicer members are crossings that depend on the read asking (NonEmptyTest#testCalculatedSlicerMember).
   * False while the member's own set is being evaluated.
   */
  public static boolean aggregatesNothing( Member member, Evaluator evaluator ) {
    if ( !member.isCalculated() || !( member.getExpression() instanceof ResolvedFunCallImpl fun )
      || fun.getArgCount() < 1
      || !"Aggregate".equalsIgnoreCase( fun.getFunDef().getFunctionMetaData().operationAtom().name() )
      || !ofMemberLiterals( fun.getArg( 0 ) ) ) {
      return false;
    }
    Set<Member> expanding = EXPANDING.get();
    if ( !expanding.add( member ) ) {
      return false;
    }
    // the set as it is, not as the read asking reads its own sets (non-empty, in the read's context)
    Evaluator asASet = evaluator.push();
    asASet.setNonEmpty( false );
    try {
      return !asASet.getSetEvaluator( fun.getArg( 0 ), true ).evaluateTupleIterable().iterator().hasNext();
    } finally {
      expanding.remove( member );
    }
  }

  // Cache(...) is the compiler's wrapper around a constant part
  private static final Set<String> SET_ALGEBRA =
    Set.of( "{}", "()", "except", "intersect", "union", "distinct", "cache" );

  /** Whether a set expression is member literals and the set algebra over them: its value needs no context. */
  private static boolean ofMemberLiterals( Expression exp ) {
    if ( exp instanceof MemberExpression memberExpression ) {
      return !memberExpression.getMember().isCalculated();
    }
    if ( exp instanceof ResolvedFunCall call
      && SET_ALGEBRA.contains( call.getFunDef().getFunctionMetaData().operationAtom().name().toLowerCase( Locale.ROOT ) ) ) {
      for ( Expression arg : call.getArgs() ) {
        if ( !( arg instanceof Literal ) && !ofMemberLiterals( arg ) ) {
          return false;
        }
      }
      return true;
    }
    return false;
  }

  public static TupleConstraintStruct expandSupportedCalculatedMembers( List<Member> members, Evaluator evaluator ) {
    return expandSupportedCalculatedMembers( members, evaluator, false );
  }

  public static TupleConstraintStruct expandSupportedCalculatedMembers( List<Member> members, Evaluator evaluator,
      boolean disjointSlicerTuples ) {
    TupleConstraintStruct expandedSet = new TupleConstraintStruct();
    for ( Member member : members ) {
      expandSupportedCalculatedMember( member, evaluator, disjointSlicerTuples, expandedSet );
    }
    return expandedSet;
  }

  public static void expandSupportedCalculatedMember( Member member, Evaluator evaluator,
      TupleConstraintStruct expandedSet ) {
    expandSupportedCalculatedMember( member, evaluator, false, expandedSet );
  }

  public static void expandSupportedCalculatedMember( Member member, Evaluator evaluator, boolean disjointSlicerTuples,
      TupleConstraintStruct expandedSet ) {
    if ( member.isCalculated() && isSupportedCalculatedMember( member ) ) {
      Set<Member> expanding = EXPANDING.get();
      if ( !expanding.add( member ) ) {
        // the member's own set is being evaluated and asks for the slicer again ([C2] AS Aggregate(NonEmpty(...)) in
        // the slicer: the NonEmpty reads under it): the member stays itself, a calculated member, and the read that
        // asked declines -- expanding it again evaluated the set while it was evaluated
        expandedSet.addMember( member );
        return;
      }
      try {
        expandExpressions( member, null, evaluator, expandedSet );
      } finally {
        expanding.remove( member );
      }
    } else if ( member instanceof CompoundSlicerMember ) {
      // the placeholder of a compound slicer in either tree: ROLAP's CompoundSlicerRolapMember or the shared
      // CompoundSlicerMemberImpl of the bound tree (ResultImpl.compoundSlicerPlaceholder); missed, it counted as a
      // calculated member, was dropped, and a native read lost the whole slicer restriction
      if ( !disjointSlicerTuples ) {
        expandedSet.addMember( replaceCompoundSlicerPlaceholder( member, (EvaluatorImpl) evaluator ) );
      }
    } else {
      // just the member
      expandedSet.addMember( member );
    }
  }

  public static Member replaceCompoundSlicerPlaceholder( Member member, EvaluatorImpl evaluator ) {
    Set<Member> slicerMembers = evaluator.getSlicerMembersByHierarchy().get( member.getHierarchy() );
    if ( slicerMembers != null && !slicerMembers.isEmpty() ) {
      // a set that holds the All member is all of the hierarchy ({[Store 16], [All Stores]}): the first member alone
      // restricted the read to it
      for ( Member slicerMember : slicerMembers ) {
        if ( slicerMember.isAll() ) {
          return slicerMember;
        }
      }
      return slicerMembers.iterator().next();
    }
    return member;
  }

  public static void expandExpressions( Member member, Expression expression, Evaluator evaluator,
      TupleConstraintStruct expandedSet ) {
    if ( expression == null ) {
      expression = member.getExpression();
    }
    if ( expression instanceof ResolvedFunCallImpl fun ) {
      if ( fun.getFunDef() instanceof ParenthesesFunDef ) {
        assert ( fun.getArgCount() == 1 );
        expandExpressions( member, fun.getArg( 0 ), evaluator, expandedSet );
      } else if ( fun.getOperationAtom().name().equals( "+" ) ) {
        Expression[] expressions = fun.getArgs();
        for ( Expression innerExp : expressions ) {
          expandExpressions( member, innerExp, evaluator, expandedSet );
        }
      } else {
        // Extract the list of members
        expandSetFromCalculatedMember( evaluator, member, expandedSet );
      }
    } else if ( expression instanceof MemberExpression memberExpr) {
      expandedSet.addMember( memberExpr.getMember() );
    } else {
      expandedSet.addMember( member );
    }
  }

  /**
   * Check to see if this is in a list of supported calculated members. Currently, only the Aggregate and the + function
   * is supported.
   *
   * @return <i>true</i> if the calculated member is supported for native evaluation
   */
  public static boolean isSupportedCalculatedMember( final Member member ) {
    // Is it a supported function?
    return isSupportedExpressionForCalculatedMember( member.getExpression() );
  }

  public static boolean isSupportedExpressionForCalculatedMember( final Expression expression ) {
    if ( expression instanceof ResolvedFunCallImpl fun ) {
      if ( fun.getFunDef() instanceof AggregateFunDef ) {
        // a set that may hold a tuple twice is aggregated with it twice -- Analysis Services' Aggregate({Boats,
        // Garden, Boats}) is their Sum --, which the predicate a native read makes
        // of the set cannot say: such a member is not expanded, and the read declines (the native
        // TopCount picked the cities by the set counted once)
        return fun.getArgCount() == 0 || !mayHoldATupleTwice( fun.getArg( 0 ) );
      }

      if ( fun.getFunDef() instanceof ParenthesesFunDef ) {
        if ( fun.getArgs().length == 1 ) {
          for ( Expression argsExp : fun.getArgs() ) {
            if ( !isSupportedExpressionForCalculatedMember( argsExp ) ) {
              return false;
            }
          }
        }
        return true;
      }

      if ( fun.getFunDef().getFunctionMetaData().operationAtom().name().equals( "+" ) ) {
        for ( Expression argsExp : fun.getArgs() ) {
          if ( !isSupportedExpressionForCalculatedMember( argsExp ) ) {
            return false;
          }
        }
        return true;
      }
    }

    return  expression instanceof MemberExpression;
  }

  /**
   * Whether a set expression may hold a tuple twice: a set literal naming a member twice, or a set function kept with
   * its duplicates ({@code Union(…, ALL)}, {@code Generate(…, ALL)}), anywhere within it.
   */
  static boolean mayHoldATupleTwice( Expression expression ) {
    if ( !( expression instanceof ResolvedFunCallImpl fun ) ) {
      return false;
    }
    if ( fun.getFunDef() instanceof SetFunDef ) {
      Set<Member> named = new HashSet<>();
      for ( Expression arg : fun.getArgs() ) {
        if ( arg instanceof MemberExpression member && !named.add( member.getMember() ) ) {
          return true;
        }
      }
    }
    for ( Expression arg : fun.getArgs() ) {
      if ( arg instanceof SymbolLiteral symbol
          && "ALL".equalsIgnoreCase( symbol.getValue() ) ) {
        return true;
      }
      if ( mayHoldATupleTwice( arg ) ) {
        return true;
      }
    }
    return false;
  }

  private static boolean onSeveralLevels( TupleList tupleList ) {
    if ( tupleList.getArity() != 1 || tupleList.size() < 2 ) {
      return false;
    }
    Level level = null;
    for ( List<Member> tuple : tupleList ) {
      Level own = tuple.get( 0 ).getLevel();
      if ( level == null ) {
        level = own;
      } else if ( !level.equals( own ) ) {
        return true;
      }
    }
    return false;
  }

  private static TupleList withoutCoveredMembers( TupleList tupleList ) {
    List<Member> members = Util.cast( tupleList.slice( 0 ) );
    List<Member> kept = new ArrayList<>( members.size() );
    for ( Member candidate : members ) {
      boolean covered = false;
      for ( Member other : members ) {
        if ( other != candidate && !other.equals( candidate ) && !candidate.isAll()
            && ( other.isAll() || candidate.isChildOrEqualTo( other ) ) ) {
          covered = true;
          break;
        }
      }
      if ( !covered ) {
        kept.add( candidate );
      }
    }
    if ( kept.size() == members.size() ) {
      return tupleList;
    }
    TupleList result = TupleCollections.createList( 1 );
    for ( Member member : kept ) {
      result.add( List.of( member ) );
    }
    return result;
  }

  public static void expandSetFromCalculatedMember( Evaluator evaluator, Member member,
      TupleConstraintStruct expandedSet ) {
    if (!(member.getExpression() instanceof ResolvedFunCallImpl)) {
        throw new IllegalArgumentException("Expression should be instanceof ResolvedFunCall");
    }

    ResolvedFunCallImpl fun = (ResolvedFunCallImpl) member.getExpression();

    // Calling the main set evaluator to extend this.
    Expression exp = fun.getArg( 0 );
    TupleIterable tupleIterable = evaluator.getSetEvaluator( exp, true ).evaluateTupleIterable();

    TupleList tupleList = TupleCollections.materialize( tupleIterable, false );
    if ( tupleList != null && tupleList.getArity() == 1 ) {
      // a member beside one of its ancestors adds no facts: the facts of the set are the union, as Analysis Services
      // aggregates ({Boats, All Products} is All Products) -- Aggregate(Ascendants([1997].[Q1].[1])) is 1997, and the
      // read restricted to the month
      TupleList uncovered = withoutCoveredMembers( tupleList );
      if ( uncovered != tupleList ) {
        tupleList = uncovered;
        tupleIterable = uncovered;
      }
    }

    boolean disjointSlicerTuple = false;
    if ( tupleList != null ) {
      // members of one hierarchy on two levels ({[Salem], [WA]}) are read as one condition per member: factored per
      // column they became city IN (Salem) AND state IN (OR, WA), and WA lost its other cities
      disjointSlicerTuple = SlicerAnalyzer.isDisjointTuple( tupleList ) || onSeveralLevels( tupleList );
    }

    if ( disjointSlicerTuple ) {
      if ( !tupleList.isEmpty() ) {
        expandedSet.addTupleList( tupleList );
      }
    } else {
      for (List<Member> element : tupleIterable) {
        expandedSet.addMembers( element );
      }
    }
  }

  /**
   * Gets a list of unique ordinal cube members to make sure our cell request isn't unsatisfiable, following the same
   * logic as EvaluatorImpl
   *
   * @return Unique ordinal cube members
   */
  protected static List<Member> getUniqueOrdinalMembers( List<Member> members ) {
    // one member per hierarchy of the cube; the hierarchy's unique name tells them apart in either tree (the
    // ROLAP ordinal, RolapMemberBase.getHierarchyOrdinal, is the hierarchy's place in the cube)
    Set<String> currentHierarchies = new HashSet<>();
    ArrayList<Member> uniqueMembers = new ArrayList<>();

    for ( Member member : members ) {
      if ( currentHierarchies.add( member.getHierarchy().getUniqueName() ) ) {
        uniqueMembers.add( member );
      }
    }

    return uniqueMembers;
  }

  protected static Member[] expandMultiPositionSlicerMembers( Member[] members, Evaluator evaluator ) {
    Map<Hierarchy, Set<Member>> mapOfSlicerMembers = null;
    if ( evaluator instanceof EvaluatorImpl rolapEvaluator) {
      // get the slicer members from the evaluator
      mapOfSlicerMembers = rolapEvaluator.getSlicerMembersByHierarchy();
    }
    if ( mapOfSlicerMembers != null ) {
      List<Member> listOfMembers = new ArrayList<>();
      // Iterate the given list of members, removing any whose hierarchy
      // has multiple members on the slicer axis
      for ( Member member : members ) {
        Hierarchy hierarchy = member.getHierarchy();
        if ( !mapOfSlicerMembers.containsKey( hierarchy ) || mapOfSlicerMembers.get( hierarchy ).size() < 2
            || member instanceof CompoundSlicerMember ) {
          listOfMembers.add( member );
        } else {
          listOfMembers.addAll( mapOfSlicerMembers.get( hierarchy ) );
        }
      }
      members = listOfMembers.toArray( new Member[listOfMembers.size()] );
    }
    return members;
  }

  /**
   * Removes calculated and default members from an array.
   *
   * 
   * This is required only if the default member is not the ALL member. The time dimension for example, has 1997 as
   * default member. When we evaluate the query
   *
   *
   *   select NON EMPTY crossjoin(
   *     {[Time].[1998]}, [Customer].[All].children
   *  ) on columns
   *   from [sales]
   *
   *
   * the [Customer].[All].children is evaluated with the default member [Time].[1997] in the
   * evaluator context. This is wrong because the NON EMPTY must filter out Customers with no rows in the fact table for
   * 1998 not 1997. So we do not restrict the time dimension and fetch all children.
   *
   * Package visibility level used for testing
   *
   * 
   * For calculated members, effect is the same as {@link #removeCalculatedMembers(java.util.List)}.
   *
   * @param members
   *          Array of members
   * @return Members with calculated members removed (except those that are leaves in a parent-child hierarchy) and with
   *         members that are the default member of their hierarchy
   */
  public static List<Member> removeCalculatedAndDefaultMembers( List<Member> members ) {
    return removeCalculatedAndDefaultMembers( members, List.of() );
  }

  /**
   * As {@link #removeCalculatedAndDefaultMembers(List)}, but a default member the slicer names stays: WHERE
   * ([Time].[1997]) restricts the time to 1997 also where 1997 is the default, and the read of the HR crossing over
   * stores and pay types went over every year.
   */
  public static List<Member> removeCalculatedAndDefaultMembers( List<Member> members, List<Member> slicerMembers ) {
    List<Member> memberList = new ArrayList<>( members.size() );
    Iterator<Member> iterator = members.iterator();
    if ( iterator.hasNext() ) {
      Member firstMember = iterator.next();
      if ( !isMemberCalculated( firstMember ) ) {
        memberList.add( firstMember );
      }

      Member curMember;
      while ( iterator.hasNext() ) {
        curMember = iterator.next();
        if ( !isMemberCalculated( curMember )
            && ( !isMemberDefault( curMember ) || slicerMembers.contains( curMember ) ) ) {
          memberList.add( curMember );
        }
      }
    }

    return memberList;
  }

  private static boolean isMemberCalculated( Member member ) {
    // Skip calculated members (except if leaf of parent-child hier)
    return member.isCalculated() && !member.isParentChildLeaf();
  }

  private static boolean isMemberDefault( Member member ) {
    // Remove members that are the default for their hierarchy,
    // except for the measures hierarchy.
    return member.getHierarchy().getDefaultMember().equals( member );
  }

  public static List<Member> removeCalculatedMembers( List<Member> members ) {
    return new FilteredIterableList<>( members, m -> !m.isCalculated() || m.isParentChildPhysicalMember() );
  }

  public static boolean containsCalculatedMember( List<Member> members ) {
    return containsCalculatedMember( members, false );
  }

  public static boolean containsCalculatedMember( List<Member> members, boolean allowExpandableMembers ) {
    for ( Member member : members ) {
      if ( member.isCalculated() ) {
        if ( allowExpandableMembers ) {
          if ( !isSupportedCalculatedMember( member ) ) {
            return true;
          }
        } else {
          return true;
        }
      }
    }
    return false;
  }
}
