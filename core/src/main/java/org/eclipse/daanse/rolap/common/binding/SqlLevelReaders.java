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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.common.binding;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.LevelType;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.olap.runtime.RuntimeDataMember;
import org.eclipse.daanse.olap.runtime.RuntimeMember;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.rolap.common.agg.ListColumnPredicate;
import org.eclipse.daanse.rolap.common.agg.ValueColumnPredicate;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.star.StarColumnPredicate;

/**
 * How a member of a level constrains a cell request, for the tree the binder builds: the strategies of
 * {@code RolapCubeLevel.LevelReader} over api members.
 *
 * <p>The all level constrains nothing; a regular level constrains its key column and, unless its members are
 * unique by key, its parent's; a parent-child level constrains like a regular one -- the closure of a parent-child
 * level, which ROLAP constrains instead of the member's own rows, comes with the closure join.
 */
final class SqlLevelReaders {

    private SqlLevelReaders() {
    }

    interface LevelReader {
        boolean constrainRequest(Member member, StarMeasureGroupBinding factGroup, CellRequest request);
    }

    static LevelReader of(SqlLevelBinding binding) {
        Level level = binding.level();
        if (level.isAll()) {
            return (member, factGroup, request) -> false;
        }
        if (level.getLevelType() == LevelType.NULL) {
            return (member, factGroup, request) -> true;
        }
        Regular regular = new Regular(binding);
        if (level.isParentChild()) {
            return new ParentChild(binding, regular);
        }
        return regular;
    }

    /**
     * RolapCubeLevel.ParentChildLevelReaderImpl: a member of a parent-child level with a closure constrains the
     * closure's ancestor column to its key, which reaches the facts of the member and every descendant and lets the
     * database aggregate. A member of the tree the binder builds stands for itself and its descendants; its data
     * member (RuntimeDataMember) for its own rows only. A drill-through reads the rows the cell sums -- the member's
     * and its descendants'; Mondrian read the member's own rows only.
     */
    private static final class ParentChild implements LevelReader {
        private final SqlLevelBinding binding;
        private final Regular regular;

        ParentChild(SqlLevelBinding binding, Regular regular) {
            this.binding = binding;
            this.regular = regular;
        }

        @Override
        public boolean constrainRequest(Member member, StarMeasureGroupBinding factGroup, CellRequest request) {
            if (member instanceof RuntimeDataMember) {
                // a data member reads the parent's own rows: its key, neither closure nor descendants, as ROLAP's
                // data member (getDataMember() null there) takes the regular reader
                return regular.constrainRequest(member, factGroup, request);
            }
            RolapStar.Column closure = binding.closureColumn(factGroup);
            if (closure == null && !member.isCalculated()
                    && member instanceof RuntimeMember inner
                    && !inner.childMembers().isEmpty()) {
                return constrainToDescendants(inner, factGroup, request);
            }
            if (closure == null || member.isCalculated()) {
                return regular.constrainRequest(member, factGroup, request);
            }
            // the closure's ancestor level is unique by key: no parent to constrain; a drill-through joins the closure
            // as the cell does and reads the subtree's rows
            request.addConstrainedColumn(closure, new ValueColumnPredicate(closure, Star.keyOf(member).key()));
            return false;
        }
        /**
         * An inner member of a parent-child level without a closure stands for its own facts and those of every
         * descendant: Mondrian computes it (RolapParentChildMemberNoClosure: Aggregate of the children and the data
         * member), the bound tree has no calculated members, so the request aggregates over the keys of the member and
         * all its descendants -- a compound predicate, as a compound slicer is one, so the cell stays one cell.
         * The loader holds a parent-child hierarchy whole, so the descendants are known.
         */
        private boolean constrainToDescendants(RuntimeMember member,
                StarMeasureGroupBinding factGroup, CellRequest request) {
            RolapStar.Column column = binding.starKeyColumn(factGroup);
            if (column == null) {
                return regular.constrainRequest(member, factGroup, request);
            }
            List<StarColumnPredicate> keys = new ArrayList<>();
            ArrayDeque<RuntimeMember> open = new ArrayDeque<>();
            open.add(member);
            while (!open.isEmpty()) {
                RuntimeMember next = open.poll();
                keys.add(new ValueColumnPredicate(column, Star.keyOf(next).key()));
                open.addAll(next.childMembers());
            }
            BitKey bitKey =
                    BitKey.Factory.makeBitKey(column.getStar().getColumnCount());
            bitKey.set(column.getBitPosition());
            request.addAggregateList(bitKey,
                    new ListColumnPredicate(column, keys));
            return false;
        }

    }

    /** RolapCubeLevel.RegularLevelReader over the binding. */
    private static final class Regular implements LevelReader {
        private final SqlLevelBinding binding;

        Regular(SqlLevelBinding binding) {
            this.binding = binding;
        }

        @Override
        public boolean constrainRequest(Member member, StarMeasureGroupBinding factGroup, CellRequest request) {
            if (Star.modelLevel(member.getLevel()) != binding.level()) {
                throw new IllegalArgumentException("getLevel should same as : cubeLevel");
            }
            Object memberKey = Star.keyOf(member).key();
            if (memberKey == null) {
                if (member == member.getHierarchy().getNullMember()) {
                    // cannot form a request if one of the members is null
                    return true;
                } else {
                    throw Util.newInternal("why is key null?");
                }
            }
            RolapStar.Column column = binding.starKeyColumn(factGroup);
            if (column == null) {
                // This hierarchy is not one which qualifies the starMeasure
                // (this happens in virtual cubes). The starMeasure only has
                // a value for the 'all' member of the hierarchy (or for the
                // default member if the hierarchy has no 'all' member)
                return member != member.getHierarchy().getDefaultMember()
                    || member.getHierarchy().hasAll();
            }
            boolean isMemberCalculated = member.isCalculated();
            final StarColumnPredicate predicate;
            if (isMemberCalculated && !member.isParentChildLeaf()) {
                predicate = null;
            } else {
                predicate = new ValueColumnPredicate(column, memberKey);
            }
            // use the member as constraint; this will give us some
            //  optimization potential
            request.addConstrainedColumn(column, predicate);
            if (request.extendedContext
                && binding.nameExp().isPresent())
            {
                final RolapStar.Column nameColumn = column.getNameColumn();
                assert nameColumn != null;
                request.addConstrainedColumn(nameColumn, null);
            }
            if (isMemberCalculated) {
                return false;
            }
            // If member is unique without reference to its parent,
            // no further constraint is required.
            if (binding.isUnique()) {
                return false;
            }
            // Constrain the parent member, if any.
            Member parent = member.getParentMember();
            while (true) {
                if (parent == null) {
                    return false;
                }
                Level level = parent.getLevel();
                if (level == binding.level()) {
                    // We are looking at a parent in a parent-child hierarchy,
                    // for example, we have moved from Fred to Fred's boss,
                    // Wilma. We don't want to include Wilma's key in the
                    // request.
                    parent = parent.getParentMember();
                    continue;
                }
                return Star.of(level).constrainRequest(parent, factGroup, request);
            }
        }
    }
}
