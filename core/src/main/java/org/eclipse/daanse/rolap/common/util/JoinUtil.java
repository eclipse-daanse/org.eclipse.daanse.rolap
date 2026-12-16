/*
 * Copyright (c) 2022 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena, Stefan Bischof - initial
 *
 */
package org.eclipse.daanse.rolap.common.util;

import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.rolap.common.RolapRuntimeException;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;

public class JoinUtil {

    private JoinUtil() {
        // constructor
    }

    public static RelationalSource left(JoinSource join) {
        if (join != null && join.getLeft() != null) {
            return join.getLeft().getSource();
        }
        throw new RolapRuntimeException("Join left error");
    }

    public static RelationalSource right(JoinSource join) {
        if (join != null && join.getRight() != null) {
            return join.getRight().getSource();
        }
        throw new RolapRuntimeException("Join right error");
    }

    public static void changeLeftRight(JoinSource join, RelationalSource left, RelationalSource right) {
        join.getLeft().setSource(left);
        join.getRight().setSource(right);
    }

    /**
     * Returns the alias of the left join key, defaulting to left's
     * alias if left is a table.
     */
    public static String getLeftAlias(JoinSource join) {
        if (join.getLeft() != null && join.getLeft().getAlias() != null) {
            return join.getLeft().getAlias();
        }
        RelationalSource left = left(join);
        if (left instanceof JoinSource innerJoin) {
            return getLeftAlias(innerJoin);
        }
        if (left != null) {
            return RelationUtil.getAlias(left);
        }
        throw Util.newInternal(
            new StringBuilder("alias is required because ").append(left).append(" is not a table").toString());
    }

    /**
     * Returns the alias of the right join key, defaulting to right's
     * alias if right is a table.
     */
    public static String getRightAlias(JoinSource join) {
        if (join.getRight() != null && join.getRight().getAlias() != null) {
            return join.getRight().getAlias();
        }
        RelationalSource right = right(join);
        if (right instanceof JoinSource j) {
            return getLeftAlias(j);
        }
        if (right != null) {
            return RelationUtil.getAlias(right);
        }
        throw Util.newInternal(
            new StringBuilder("alias is required because ").append(right).append(" is not a table").toString());
    }

}
