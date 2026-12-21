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
package org.eclipse.daanse.rolap.common.catalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.access.db.AccessDatabaseColumn;
import org.eclipse.daanse.olap.api.access.db.AccessDatabaseSchema;
import org.eclipse.daanse.olap.api.access.db.AccessDatabaseTable;
import org.eclipse.daanse.olap.api.calc.Calc;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.db.DatabaseColumn;
import org.eclipse.daanse.olap.api.element.db.DatabaseSchema;
import org.eclipse.daanse.olap.api.element.db.DatabaseTable;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.evaluator.NativeEvaluator;
import org.eclipse.daanse.olap.api.function.FunctionDefinition;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.element.db.DatabaseSchemaImpl;
import org.eclipse.daanse.olap.element.db.DatabaseTableImpl;
import org.eclipse.daanse.olap.fun.VanishesWithFacts;
import org.eclipse.daanse.olap.runtime.RuntimeCatalog;
import org.eclipse.daanse.olap.runtime.RuntimeCatalogReader;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.olap.runtime.RuntimeMember;
import org.eclipse.daanse.rolap.common.constraint.SqlContextConstraint;
import org.eclipse.daanse.rolap.common.sql.MemberChildrenConstraint;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.rolap.common.constraint.MeasureConflictDetector;
import org.eclipse.daanse.rolap.common.sql.SqlConstraintFactory;
import org.eclipse.daanse.rolap.common.sql.TupleConstraint;
import org.eclipse.daanse.olap.calc.base.compiler.EvaluatorSimplifier;

/**
 * The SQL family's reader of a catalog the binder bound: the runtime's reader, with what the family can do
 * beyond it -- native set evaluation through the family's registry, and children read under a context over
 * the family's SQL.
 *
 * <p>Context-constrained reads are a capability of this reader, not of the member source: the constraint is
 * made of the evaluator ({@link SqlConstraintFactory}); where it carries no restriction, the loader's members
 * answer. Children are filtered to the keys the constraint lets through, read over the ROLAP reader's route
 * ({@code MemberChildrenRouter}); the level members of a constrained read come from the loader, which is
 * right for the result (NON EMPTY is decided by the cell front) and only reads more than needed.
 */
public class SqlCatalogReader extends RuntimeCatalogReader {

    private final SqlCatalogBinding family;
    private final SqlConstraintFactory sqlConstraintFactory = SqlConstraintFactory.instance();

    public SqlCatalogReader(SqlCatalogBinding family, RuntimeCatalog catalog, Role role, Context<?> context,
            RuntimeCube cube) {
        super(catalog, role, context, cube);
        this.family = family;
    }

    /** The family this reader reads through. */
    public SqlCatalogBinding family() {
        return family;
    }

    @Override
    public List<Member> getLevelMembers(Level level, Evaluator evaluator) {
        TupleConstraint constraint = sqlConstraintFactory.getLevelMembersConstraint(evaluator, new Level[] {level});
        if (constraint.getEvaluator() == null) {
            return super.getLevelMembers(level, evaluator);
        }
        // the rows TupleSqlMapper.levelMembersSql(level, constraint) names would be read and placed here
        return super.getLevelMembers(level, evaluator);
    }

    @Override
    public List<Member> getMemberChildren(Member member, Evaluator evaluator) {
        List<Member> children = super.getMemberChildren(member, evaluator);
        if (children.isEmpty() || evaluator == null || member.isCalculated()
                || !(member instanceof RuntimeMember parent)
                || member.getLevel().isParentChild() || member.getHierarchy().isRagged()
                || member.getLevel().getChildLevel() == null) {
            return children;
        }
        // the children under a slicer or NON EMPTY are the rows the context constraint lets through, read as ROLAP's
        // member reader reads them: the cells then ask for those members only, and a segment holds them
        // instead of the whole level (CacheControlTest#testMondrian1094)
        // a measure of the cells that fixes a member of this hierarchy has a value at a child without facts (the
        // NonEmptyCrossJoin over the children of Mexico City beside ([Warehouse].[...].[Jorgensen Service Storage],
        // [Measures].[Store Invoice]) keeps them): no constraint narrows the children then
        if (evaluator.isNonEmpty()) {
            Set<Member> cellMeasures =
                    VanishesWithFacts.cellMeasures(evaluator.getQuery());
            if (MeasureConflictDetector.fixesAMemberOf(
                    cellMeasures != null ? cellMeasures : evaluator.getQuery().getMeasuresMembers(),
                    member.getHierarchy())) {
                return children;
            }
        }
        MemberChildrenConstraint constraint =
                sqlConstraintFactory.getMemberChildrenConstraint(evaluator);
        if (!(constraint instanceof SqlContextConstraint)) {
            return children;
        }
        Optional<Set<Object>> keys =
                family.memberSource().childKeys(member, constraint, parent.keyPath());
        if (keys.isEmpty()) {
            return children;
        }
        List<Member> through = new ArrayList<>(children.size());
        for (Member child : children) {
            if (!(child instanceof RuntimeMember stored) || child.isCalculated()
                    || keys.get().contains(stored.keyPath().get(stored.keyPath().size() - 1))) {
                through.add(child);
            }
        }
        return through;
    }

    @Override
    public NativeEvaluator getNativeSetEvaluator(FunctionDefinition fun, Expression[] args, Evaluator evaluator,
            Calc calc) {
        if (!(evaluator instanceof EvaluatorImpl)) {
            return null;
        }
        // the native path places its members through PlacingTarget (the role's stand-ins substituted); measured
        // module by module it is never worse than the interpreter over the loader, and without it a NON EMPTY
        // CrossJoin of two large levels runs cell by cell (SortTest#testMultiLevelBrkSort: over 30 min)
        EvaluatorImpl revaluator = (EvaluatorImpl) EvaluatorSimplifier.simplifyEvaluator(calc, evaluator);
        if (evaluator.nativeEnabled()) {
            return family.nativeRegistry().createEvaluator(revaluator, fun, args,
                    getContext().getConfig().enableNativeFilter());
        }
        return null;
    }

    @Override
    public CatalogReader withLocus() {
        return Util.executionCatalogReader(family.getInternalConnection(), this);
    }

    /**
     * The database schemas the role may see, as RolapCatalogReader narrows them: a schema the role reaches whole as it
     * is, else the tables and columns its grants name.
     */
    @Override
    public List<? extends DatabaseSchema> getDatabaseSchemas() {
        Catalog catalog = getCatalog();
        Role role = getRole();
        if (role == null) {
            return catalog.getDatabaseSchemas();
        }
        return catalog.getDatabaseSchemas().stream().filter(d -> role.canAccess(d, catalog))
                .map(d -> narrowed(d, role, role.getAccess(d, catalog))).toList();
    }

    private static DatabaseSchema narrowed(
            DatabaseSchema schema, Role role,
            AccessDatabaseSchema access) {
        if (AccessDatabaseSchema.ALL.equals(access)) {
            return schema;
        }
        var narrowed = new DatabaseSchemaImpl();
        narrowed.setName(schema.getName());
        List<DatabaseTable> tables = new ArrayList<>();
        for (var table : schema.getDbTables()) {
            var tableAccess = role.getAccess(table, access);
            if (AccessDatabaseTable.ALL.equals(tableAccess)) {
                tables.add(table);
            }
            if (AccessDatabaseTable.CUSTOM.equals(tableAccess)) {
                var narrowedTable = new DatabaseTableImpl();
                narrowedTable.setName(table.getName());
                narrowedTable.setDescription(table.getDescription());
                List<DatabaseColumn> columns = new ArrayList<>();
                for (var column : table.getDbColumns()) {
                    if (AccessDatabaseColumn.ALL
                            .equals(role.getAccess(column, tableAccess))) {
                        columns.add(column);
                    }
                }
                narrowedTable.setDbColumns(columns);
                tables.add(narrowedTable);
            }
        }
        narrowed.setDbTables(tables);
        return narrowed;
    }
}
