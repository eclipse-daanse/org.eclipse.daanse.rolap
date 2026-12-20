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
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.common.binding;

import static org.eclipse.daanse.rolap.common.util.SqlExpressionResolver.getTableAlias;

import java.text.MessageFormat;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.metadata.relational.ColumnDef;
import org.eclipse.daanse.olap.metadata.relational.HierarchyRows;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.UsageJoin;
import org.eclipse.daanse.rolap.common.RolapRuntimeException;
import org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations;
import org.eclipse.daanse.rolap.element.RolapColumn;

/**
 * How a cube's facts reach one hierarchy it uses: by which fact column
 * ({@link #foreignKey()}), to which table of the hierarchy's rows ({@link #joinTable()}) and expression there
 * ({@link #joinExp()}), at which level ({@link #levelName()}), and under which prefix an aggregate table names its
 * columns ({@link #usagePrefix()}). The StarBinder makes one per hierarchy a cube uses; the aggregate-table
 * recognizers read them.
 *
 * <p>A usage is the same as another by hierarchy, name, shared dimension and foreign key -- what decides that two
 * uses join alike -- not by the expressions they were worked out to.
 *
 * @param name          the name of the dimension as the cube uses it
 * @param hierarchyName the hierarchy's name, dimension-qualified where the hierarchy has a name of its own
 * @param source        the shared dimension used, hierarchy-qualified like {@code hierarchyName}
 * @param foreignKey    the fact column the usage joins by; {@code null} for a hierarchy over the fact rows
 * @param usagePrefix   the prefix of the usage's columns in an aggregate table, or {@code null}
 * @param levelName     the level the facts join at, or {@code null} for the lowest
 * @param joinTable     the table of the hierarchy's rows that carries the joined key
 * @param joinExp       the key the facts join to
 */
public record SqlUsageBinding(String name, String hierarchyName, String source, ColumnDef foreignKey,
        String usagePrefix, String levelName, RelationalSource joinTable, SqlExpression joinExp) {

    private static final String MUST_SPECIFY_PRIMARY_KEY_FOR_HIERARCHY =
        "In usage of hierarchy ''{0}'' in cube ''{1}'', you must specify a primary key.";
    private static final String DIMENSION_USAGE_HAS_UNKNOWN_LEVEL =
        "In usage of dimension ''{0}'' in cube ''{1}'', the level ''{2}'' is unknown";
    private static final String MUST_SPECIFY_FOREIGN_KEY_FOR_HIERARCHY = """
        In usage of hierarchy ''{0}'' in cube ''{1}'', you must specify a foreign key, because the hierarchy table is different from the fact table.
    """;
    private static final String MUST_SPECIFY_PRIMARY_KEY_TABLE_FOR_HIERARCHY =
        "Must specify a primary key table for hierarchy ''{0}'', because it has more than one table.";

    /**
     * Works a usage out from the description: what the facts join by ({@code UsageJoin}) and where the hierarchy's
     * rows lie ({@code HierarchyRows}); the hierarchy and its levels are the bound tree's, their key expressions
     * already aliased for the cube's join path. A hierarchy joins the facts at an explicit level, by the hierarchy's
     * primary key, or by the key of its lowest level. A model the facts cannot reach this way fails with the message
     * Mondrian gives for it.
     *
     * @param cubeName          the cube, for the messages
     * @param fact              the cube's facts, described
     * @param name              the name of the dimension as the cube uses it
     * @param sourceDimension   the name of the shared dimension used
     * @param hierarchy         the hierarchy
     * @param hierarchyRelation the hierarchy's rows as the cube's join path aliases them
     * @param join              how the facts reach the dimension; {@code null} for a dimension over the fact rows
     * @param rows              where the hierarchy's rows lie; {@code null} for the fact rows
     * @param keyExpOf          a level's key expression, as this usage's relation aliases it
     * @param sharedAliasOf     the shared relation's alias behind an alias of the cube's join path
     * @return the usage
     */
    public static SqlUsageBinding of(String cubeName, RelationalSource fact, String name, String sourceDimension,
            Hierarchy hierarchy, RelationalSource hierarchyRelation, UsageJoin join, HierarchyRows rows,
            Function<Level, SqlExpression> keyExpOf,
            UnaryOperator<String> sharedAliasOf) {
        ColumnDef foreignKey = join == null ? null : join.foreignKey();
        String hierarchyName = qualifiedName(hierarchy.getName(), hierarchy.getDimension().getName());
        int index = hierarchyName == null ? -1 : hierarchyName.indexOf('.');
        String source = hierarchyName == null || index == -1 ? sourceDimension
                : sourceDimension + '.' + hierarchyName.substring(index + 1);
        RelationalSource joinTable;
        SqlExpression joinExp;
        if (join != null && join.level() != null) {
            // 1. an explicit level of the usage
            Level joinLevel = Util.lookupHierarchyLevel(hierarchy, join.level());
            if (joinLevel == null) {
                throw new OlapRuntimeException(MessageFormat.format(DIMENSION_USAGE_HAS_UNKNOWN_LEVEL,
                        hierarchy.getUniqueName(), cubeName, join.level()));
            }
            joinExp = keyExpOf.apply(joinLevel);
            joinTable = findJoinTable(hierarchy, hierarchyRelation, sharedAliasOf.apply(getTableAlias(joinExp)));
        } else if (rows != null && rows.primaryKey() != null) {
            // 2. the hierarchy's primary key, with its table where the hierarchy is a join
            String pkTable = rows.primaryKeyTable() != null ? rows.primaryKeyTable()
                    : rows.primaryKey() instanceof PhysicalColumnDef physical && physical.table() != null
                            ? physical.table().name() : null;
            joinTable = findJoinTable(hierarchy, hierarchyRelation, pkTable);
            joinExp = new RolapColumn(DescribedRelations.alias(joinTable), rows.primaryKey().name());
        } else {
            // 3. neither: the key of the lowest level
            joinExp = keyExpOf.apply(hierarchy.getLevels().getLast());
            joinTable = findJoinTable(hierarchy, hierarchyRelation, sharedAliasOf.apply(getTableAlias(joinExp)));
        }
        // unless the hierarchy draws from the fact table, the facts need a join expression and a foreign key
        if (!DescribedRelations.equalsQuery(joinTable, fact)) {
            if (joinExp == null) {
                throw new OlapRuntimeException(MessageFormat.format(MUST_SPECIFY_PRIMARY_KEY_FOR_HIERARCHY,
                        hierarchy.getUniqueName(), cubeName));
            }
            if (foreignKey == null) {
                throw new OlapRuntimeException(MessageFormat.format(MUST_SPECIFY_FOREIGN_KEY_FOR_HIERARCHY,
                        hierarchy.getUniqueName(), cubeName));
            }
        }
        return new SqlUsageBinding(name, hierarchyName, source, foreignKey, join == null ? null : join.usagePrefix(),
                join == null ? null : join.level(), joinTable, joinExp);
    }

    /** The table of a hierarchy's relation a usage joins by. */
    private static RelationalSource findJoinTable(Hierarchy hierarchy, RelationalSource relation, String tableName) {
        if (tableName == null) {
            // a snowflake is answered with its join, not with the primary key table
            if (relation == null) {
                throw new OlapRuntimeException(MessageFormat.format(MUST_SPECIFY_PRIMARY_KEY_TABLE_FOR_HIERARCHY,
                        hierarchy.getUniqueName()));
            }
            return relation;
        }
        RelationalSource table = find(relation, tableName);
        if (table == null) {
            throw Util.newError("no table '" + tableName + "' found in hierarchy " + hierarchy.getUniqueName());
        }
        return table;
    }

    /** The hierarchy's name, dimension-qualified where it has one of its own. */
    private static String qualifiedName(String hierarchyName, String dimensionName) {
        if (hierarchyName == null || hierarchyName.isEmpty() || hierarchyName.equals(dimensionName)) {
            return hierarchyName;
        }
        return dimensionName + '.' + hierarchyName;
    }

    /**
     * The table of a relation by name: a table by its table name, a view or an inline table by its alias, a join by
     * either side, left first.
     */
    private static RelationalSource find(RelationalSource relationOrJoin, String tableName) {
        return switch (relationOrJoin) {
        case RelationalSource.Inline inline -> tableName.equals(inline.givenAlias()) ? inline : null;
        case RelationalSource.Table table -> tableName.equals(table.table().name()) ? table : null;
        case RelationalSource.SqlSelect view -> tableName.equals(view.givenAlias()) ? view : null;
        case RelationalSource.Join join -> {
            RelationalSource found = find(join.left().source(), tableName);
            yield found != null ? found : find(join.right().source(), tableName);
        }
        case null -> throw new RolapRuntimeException("Rlation: find error");
        };
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SqlUsageBinding other && hierarchyName.equals(other.hierarchyName)
                && Util.equalName(name, other.name) && Util.equalName(source, other.source)
                && Objects.equals(foreignKey, other.foreignKey);
    }

    @Override
    public int hashCode() {
        int h = 0;
        h = Util.hash(h, hierarchyName);
        h = Util.hash(h, name);
        h = Util.hash(h, source);
        h = Util.hash(h, foreignKey);
        return h;
    }

    @Override
    public String toString() {
        return "usage " + name + " of hierarchy " + hierarchyName + " (source " + source + ", foreign key "
                + foreignKey + ", level " + levelName + ")";
    }
}
