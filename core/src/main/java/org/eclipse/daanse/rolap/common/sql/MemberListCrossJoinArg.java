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

import java.util.HashSet;
import org.eclipse.daanse.olap.fun.sort.Sorter;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Level;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;

/**
 * Represents an enumeration {member1, member2, ...}.
 * All members must to the same level and are non-calculated.
 */
public class MemberListCrossJoinArg implements CrossJoinArg {
    private final List<Member> members;
    private final Level level;
    private final boolean restrictMemberTypes;
    private final boolean hasCalcMembers;
    private final boolean hasNonCalcMembers;
    private final boolean hasAllMember;
    private final boolean exclude;

    private MemberListCrossJoinArg(
        Level level,
        List<Member> members,
        boolean restrictMemberTypes,
        boolean hasCalcMembers,
        boolean hasNonCalcMembers,
        boolean hasAllMember,
        boolean exclude)
    {
        this.level = level;
        this.members = members;
        this.restrictMemberTypes = restrictMemberTypes;
        this.hasCalcMembers = hasCalcMembers;
        this.hasNonCalcMembers = hasNonCalcMembers;
        this.hasAllMember = hasAllMember;
        this.exclude = exclude;
    }

    private static boolean isArgSizeSupported(
        EvaluatorImpl evaluator,
        int argSize)
    {
        boolean argSizeNotSupported = false;

        // Note: arg size 0 is accepted as valid CJ argument
        // This is used to push down the "1 = 0" predicate
        // into the emerging CJ so that the entire CJ can
        // be natively evaluated.

        // First check that the member list will not result in a predicate
        // longer than the underlying DB could support.
        int maxConstraints = evaluator.getQuery().getConnection().getContext().getConfig().maxConstraints();
        if (argSize > maxConstraints) {
            argSizeNotSupported = true;
        }

        return !argSizeNotSupported;
    }


    /**
     * Creates an instance of {@link CrossJoinArg},
     * or returns null if the arguments are invalid. This method also
     * records properties of the member list such as containing
     * calc/non calc members, and containing the All member.
     *
     * If restrictMemberTypes is set, then the resulting argument could
     * contain calculated members. The newly created CrossJoinArg is marked
     * appropriately for special handling downstream.
     *
     * If restrictMemberTypes is false, then the resulting argument
     * contains non-calculated members of the same level (after filtering
     * out any null members).
     *
     * @param evaluator the current evaluator
     * @param args members in the list
     * @param restrictMemberTypes whether calculated members are allowed
     * @param exclude Whether to exclude tuples that match the predicate
     * @return MemberListCrossJoinArg if member list is well formed,
     *   null if not.
     */
    public static CrossJoinArg create(
        EvaluatorImpl evaluator,
        final List<Member> args,
        final boolean restrictMemberTypes,
        boolean exclude)
    {
        // First check that the member list will not result in a predicate
        // longer than the underlying DB could support.
        if (!isArgSizeSupported(evaluator, args.size())) {
            return null;
        }

        Level level = null;
        Level nullLevel = null;
        boolean hasCalcMembers = false;
        boolean hasNonCalcMembers = false;

        // Crossjoin Arg is an empty member list.
        // This is used to push down the constant "false" condition to the
        // native evaluator.
        if (args.isEmpty()) {
            hasNonCalcMembers = true;
        }
        boolean hasAllMember = false;
        for (Member m : args) {
            if (m.isNull()) {
                // we're going to filter out null members anyway;
                // don't choke on the fact that their level
                // doesn't match that of others
                nullLevel = m.getLevel();
                continue;
            }

            // If "All" member, native evaluation is not possible
            // because "All" member does not have a corresponding
            // relational representation.
            //
            // "All" member is ignored during SQL generation.
            // The complete MDX query can be evaluated natively only
            // if there is non all member on at least one level;
            // otherwise the generated SQL is an empty string.
                //
            if (m.isAll()) {
                hasAllMember = true;
            }

            if (m.isCalculated() && !m.isParentChildLeaf()) {
                if (restrictMemberTypes) {
                    return null;
                }
                hasCalcMembers = true;
            } else {
                hasNonCalcMembers = true;
            }
            // the SQL family reads the model's level: the members of a bound parent-child hierarchy sit on a level
            // per depth but read one column, so leaves of different depths make one argument
            Level own = Star.modelLevel(m.getLevel());
            if (level == null) {
                level = own;
            } else if (!Star.sameElement(level, own)) {
                // Members should be on the same level.
                return null;
            }
        }
        if (level == null) {
            // all members were null; use an arbitrary one of the
            // null levels since the SQL predicate is going to always
            // fail anyway
            level = nullLevel;
        }

        // level will be null for an empty CJ input that is pushed down
        // to the native evaluator.
        // This case is not treated as a non-native input.
        // a level without a star binding (the null member's level of the bound tree) has nothing to read natively
        if ((level != null) && (Star.of(level) == null || !Star.of(level).isSimple()
            && !supportedParentChild(level, args)))
        {
            return null;
        }
        List<Member> members = new ArrayList<>();

        for (Member m : args) {
            if (m.isNull()) {
                // filter out null members
                continue;
            }
            members.add(m);
        }
        if (!exclude && namesAMemberTwice(members)) {
            return null;
        }

        return new MemberListCrossJoinArg(
            level, members, restrictMemberTypes,
            hasCalcMembers, hasNonCalcMembers, hasAllMember, exclude);
    }

    /**
     * Whether the list names a member twice. The native read is an IN list and answers each member once; CrossJoin
     * under NON EMPTY keeps a member named twice twice (Analysis Services), so such a list is left to the calc. The
     * order the list gives is restored on the native answer ({@code RolapNativeSet}).
     */
    private static boolean namesAMemberTwice(List<Member> members) {
        return new HashSet<>(members).size() < members.size();
    }

    /**
     * Whether the members stand in the order of the hierarchy, the order the native read answers them in.
     */
    public boolean inHierarchyOrder() {
        for (int i = 1; i < members.size(); i++) {
            if (Sorter.compareHierarchically(members.get(i - 1), members.get(i),
                false) > 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean supportedParentChild(
        Level level, List<Member> args)
    {
        if (level.isParentChild()) {
            boolean allArgsLeaf = true;
            for (Member rolapMember : args) {
            if (!rolapMember.isParentChildLeaf()) {
                allArgsLeaf = false;
                break;
            }
        }
            return allArgsLeaf;
        }
        return false;
    }

    @Override
	public Level getLevel() {
        return level;
    }

    @Override
	public List<Member> getMembers() {
        return members;
    }

    /** Whether this arg excludes (rather than includes) its members — mirrors the {@code exclude} flag the
     *  {@code addConstraint} passes to {@code MemberConstraintWriter.addMemberConstraint}. */
    public boolean isExclude() {
        return exclude;
    }

    /** Whether calculated members are restricted — the {@code restrictMemberTypes} flag {@code addConstraint}
     *  passes to {@code MemberConstraintWriter.addMemberConstraint}. */
    public boolean isRestrictMemberTypes() {
        return restrictMemberTypes;
    }

    @Override
	public boolean isPreferInterpreter(boolean joinArg) {
        if (joinArg) {
            // If this enumeration only contains calculated members,
            // prefer non-native evaluation.
            return hasCalcMembers && !hasNonCalcMembers;
        } else {
            // For non-join usage, always prefer non-native
            // eval, since the members are already known.
            return true;
        }
    }

    /**
     * Returns whether the input CJ arg is empty.
     *
     * This is used to selectively push down empty input arg into the
     * native evaluator.
     *
     * @return whether the input CJ arg is empty
     */
    public boolean isEmptyCrossJoinArg() {
        return (level == null && members.isEmpty());
    }

    public boolean hasCalcMembers() {
        return hasCalcMembers;
    }

    public boolean hasAllMember() {
        return hasAllMember;
    }

    @Override
	public int hashCode() {
        return Objects.hash(members, level, restrictMemberTypes, exclude);
    }

    @Override
	public boolean equals(Object obj) {
        if (!(obj instanceof MemberListCrossJoinArg that)) {
            return false;
        }
        return this.restrictMemberTypes == that.restrictMemberTypes
            && this.exclude == that.exclude
            && Objects.equals(this.level, that.level)
            && this.members.equals(that.members);
    }
}
