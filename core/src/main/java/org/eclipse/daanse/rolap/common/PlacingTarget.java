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
package org.eclipse.daanse.rolap.common;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.common.StandardProperty;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.provider.api.spi.MemberKeys;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.runtime.MemberLoader;
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.StarLevelBinding;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.olap.api.sql.SqlExpression;

/**
 * A target of the bound tree: it reads the rows the tuple reader's SQL projects for its level -- per level
 * from the top down the key, the caption, the ordinal columns that are not the key and the level's properties
 * (its name among them), as the ROLAP target reads them -- and places each row's member through the
 * hierarchy's {@link MemberLoader#place}. A member that is in the tree already is the object it was; the
 * loader keeps its own cache, so the ROLAP member cache and builder have no part here.
 *
 * <p>A row of a parent-child level names the member's parent key ahead of its own, not the path from the top:
 * the member is found by its key in the hierarchy the loader reads in full ({@link MemberLoader#byKey}) --
 * the loader holds a parent-child hierarchy whole anyway once its members are asked for.
 */
final class PlacingTarget extends TargetBase {

    private final List<Level> path = new ArrayList<>();
    private final MemberLoader loader;
    private final UnaryOperator<Member> substitute;

    PlacingTarget(Level level, List<Member> srcMembers, UnaryOperator<Member> substitute) {
        super(srcMembers, level, null);
        for (Level each : level.getHierarchy().getLevels()) {
            if (!each.isAll() && each.getDepth() <= level.getDepth()) {
                path.add(each);
            }
        }
        this.loader = ((RuntimeHierarchy) level.getHierarchy()).loader();
        this.substitute = substitute;
    }

    /** Whether the level is one of the bound tree, which this target places. */
    static boolean places(Level level) {
        return level != null && level.getHierarchy() instanceof RuntimeHierarchy;
    }

    /** Whether the rows' order keys are kept: only under compareSiblingsByOrderKey, as ROLAP reads them. */
    private boolean orderKeys;

    void orderKeys(boolean orderKeys) {
        this.orderKeys = orderKeys;
    }

    @Override
    public void open() {
        setList(new ArrayList<>());
    }

    @Override
    int internalAddRow(SqlStatement stmt, int column) throws SQLException {
        List<SqlStatement.Accessor> accessors = stmt.getAccessors();
        List<MemberSpec> row = new ArrayList<>(path.size());
        Object parentChildKey = null;
        for (Level level : path) {
            StarLevelBinding binding = Star.of(level);
            if (level.isParentChild() && binding.parentExp().isPresent()) {
                // the parent key the SQL projects ahead of the level key (TupleSqlMapper); the loader knows the parent
                column++;
            }
            Object key = accessors.get(column++).get();
            if (level.isParentChild()) {
                parentChildKey = key;
            }
            Object caption = binding.captionExp().isPresent() ? accessors.get(column++).get() : null;
            Object ordinal = null;
            for (SqlExpression ordinalExp : binding.ordinalExps()) {
                if (!ordinalExp.equals(binding.keyExp())) {
                    Object value = accessors.get(column++).get();
                    if (ordinal == null) {
                        ordinal = value;
                    }
                }
            }
            String name = null;
            Map<String, Object> properties = new LinkedHashMap<>();
            for (RolapProperty property : binding.starProperties()) {
                Object value = accessors.get(column++).get();
                if (StandardProperty.NAME.getName().equals(property.getName())) {
                    // a name column holding NULL names the member by the null literal (RolapMemberBase)
                    name = value == null ? RolapUtil.mdxNullLiteral() : value.toString();
                } else {
                    properties.put(property.getName(), value);
                }
            }
            row.add(new MemberSpec(key == null ? MemberKeys.MISSING : key, name,
                    caption == null ? null : caption.toString(), null,
                    orderKeyOf(ordinal, key, binding), null, properties));
        }
        // under a role the placed member is the role's stand-in where it has one (the all member a role cuts down,
        // a member with hidden descendants), as ROLAP's restricted reader builds it (SubstitutingMemberReader)
        // an all level reads no column: its row is empty and places the all member
        Level last = path.isEmpty() ? null : path.get(path.size() - 1);
        Member placed;
        if (last != null && last.isParentChild()) {
            Object key = parentChildKey;
            placed = loader.byKey(last, key).orElseThrow(() -> new IllegalStateException(
                    "The native read names the member with key " + key + " in " + last.getUniqueName()
                            + ", which the hierarchy does not hold"));
        } else {
            placed = loader.place(List.of(row)).get(0);
        }
        Member member = substitute.apply(placed);
        setCurrMember(member);
        getList().add(member);
        return column;
    }

    /**
     * The order key of a placed member under compareSiblingsByOrderKey, as ROLAP's SqlMemberSource sets it: the
     * ordinal column, or without one the key, a NULL key as the null value every NULL key shares.
     */
    private Comparable<?> orderKeyOf(Object ordinal, Object key, StarLevelBinding binding) {
        if (!orderKeys) {
            return null;
        }
        if (ordinal instanceof Comparable<?> comparable) {
            return comparable;
        }
        if (binding.ordinalExps().stream().allMatch(e -> e.equals(binding.keyExp()))) {
            return key == null ? Util.sqlNullValue
                    : key instanceof Comparable<?> comparable ? comparable : key.toString();
        }
        return null;
    }

    @Override
    public List<Member> close() {
        return getList();
    }
}
