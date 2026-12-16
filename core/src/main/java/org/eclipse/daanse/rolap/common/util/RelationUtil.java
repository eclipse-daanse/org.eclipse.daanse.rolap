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

import static org.eclipse.daanse.rolap.common.util.JoinUtil.left;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.right;

import java.util.Objects;

import org.eclipse.daanse.rolap.common.RolapRuntimeException;
import org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;

public class RelationUtil {

    private RelationUtil() {
        // constructor
    }

    public static RelationalSource find(RelationalSource relationOrJoin, String tableName) {
        switch (relationOrJoin) {
        case InlineTableSource inlineTable -> {
            return tableName.equals(inlineTable.getAlias()) ? relationOrJoin : null;
        }
        case TableSource table -> {
            if (tableName.equals(table.getTable().getName())) {
                return relationOrJoin;
            } else {
                    return null; //old version of code had wrong condition with equals
            }
        }
        case SqlSelectSource view -> {
            if (tableName.equals(view.getAlias())) {
                return relationOrJoin;
            } else {
                return null;
            }
        }
        case JoinSource join -> {
        	RelationalSource relation = find(left(join), tableName);
            if (relation == null) {
                relation = find(right(join), tableName);
            }
            return relation;
        }
        case null, default -> {
        }
        }

        throw new RolapRuntimeException("Rlation: find error");
    }

    public static String getAlias(RelationalSource relation) {
        if (relation instanceof TableSource table) {
            return (table.getAlias() != null) ? table.getAlias() : table.getTable() != null ? table.getTable().getName() : null;
        }
        else {
            return relation.getAlias();
        }
    }

    public static String getTableName(RelationalSource relation) {
        if (relation instanceof TableSource table) {
            return table.getTable() != null ? table.getTable().getName() : null;
        }
        else {
            return relation.getAlias();
        }
    }

    public static boolean equals(RelationalSource relation, Object o) {
        if (relation instanceof SqlSelectSource view) {
            if (o instanceof SqlSelectSource that) {
                if (!Objects.equals(relation.getAlias(), that.getAlias())) {
                    return false;
                }
                if (
                    view.getSql() == null || that.getSql() == null
                    || view.getSql().getDialectStatements() == null || that.getSql().getDialectStatements() == null
                    || view.getSql().getDialectStatements().size() != that.getSql().getDialectStatements().size()) {
                    return false;
                }
                for (int i = 0; i < view.getSql().getDialectStatements().size(); i++) {
                    if (view.getSql().getDialectStatements().get(i).getBody() == null || that.getSql().getDialectStatements().get(i).getBody() == null || 
                    		!Objects.equals(view.getSql().getDialectStatements().get(i).getBody(), that.getSql().getDialectStatements().get(i).getBody()))
                    {
                        return false;
                    }
                    if (view.getSql().getDialectStatements().get(i).getDialects() == null || that.getSql().getDialectStatements().get(i).getDialects() == null
                        || view.getSql().getDialectStatements().get(i).getDialects().size() != that.getSql().getDialectStatements().get(i).getDialects().size()) {
                        return false;
                    }
                    for (int j = 0; j< view.getSql().getDialectStatements().get(i).getDialects().size(); j++) {
                        if (!view.getSql().getDialectStatements().get(i).getDialects().get(j).equals(that.getSql().getDialectStatements().get(i).getDialects().get(j))) {
                            return false;
                        }
                    }
                    return true;
                }
                return true;
            } else {
                return false;
            }
        }
        if (relation instanceof TableSource table) {
            if (o instanceof TableSource that) {
                return table.getTable() != null &&  that.getTable() != null && 
                	table.getTable().getName().equals(that.getTable().getName()) &&
                    Objects.equals(relation.getAlias(), that.getAlias()) &&
                    Objects.equals(table.getTable().getNamespace(), that.getTable().getNamespace());
            } else {
                return false;
            }
        }
        if (relation instanceof InlineTableSource) {
            if (o instanceof InlineTableSource that) {
                return relation.getAlias().equals(that.getAlias());
            } else {
                return false;
            }

        }
        return relation == o;
    }

    public static int hashCode(RelationalSource relation) {
        if (relation instanceof TableSource) {
            return toString(relation).hashCode();
        }
        if (relation instanceof InlineTableSource) {
            return toString(relation).hashCode();
        }
        return System.identityHashCode(relation);
    }

    private static Object toString(RelationalSource relation) {
        if (relation instanceof TableSource table) {
            return (table.getTable().getNamespace() == null || table.getTable().getNamespace().getName() == null) ?
                table.getTable().getName() :
                new StringBuilder(table.getTable().getNamespace().getName()).append(".").append(table.getTable().getName()).toString();
        }
        if (relation instanceof JoinSource join) {
            return new StringBuilder("(").append(left(join)).append(") join (").append(right(join)).append(") on ")
                .append(join.getLeft().getAlias()).append(".").append(join.getLeft().getKey()).append(" = ")
                .append(join.getRight().getAlias()).append(".").append(join.getRight().getKey()).toString();
        }
        if (relation instanceof InlineTableSource) {
            return "<inline data>";
        }
        return relation.toString();
    }

}
