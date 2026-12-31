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

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.provider.api.spi.MemberKeys;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.SqlRender;
import org.eclipse.daanse.rolap.common.SqlStatement;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.StarLevelBinding;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.statement.api.Predicates;
import org.eclipse.daanse.sql.statement.api.SelectStatementBuilder;
import org.eclipse.daanse.sql.statement.api.expression.Predicate;
import org.eclipse.daanse.sql.statement.api.expression.SqlExpression;
import org.eclipse.daanse.sql.statement.api.model.Projection;
import org.eclipse.daanse.sql.statement.api.model.SelectStatement;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.access.db.AccessDatabaseColumn;
import org.eclipse.daanse.olap.api.access.db.AccessDatabaseSchema;
import org.eclipse.daanse.olap.api.access.db.AccessDatabaseTable;
import org.eclipse.daanse.olap.api.calc.Calc;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.catalog.DimensionRows;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.db.DatabaseColumn;
import org.eclipse.daanse.olap.api.element.db.DatabaseSchema;
import org.eclipse.daanse.olap.api.element.db.DatabaseTable;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.evaluator.NativeEvaluator;
import org.eclipse.daanse.olap.api.execution.Execution;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.api.execution.ExecutionMetadata;
import org.eclipse.daanse.olap.api.function.FunctionDefinition;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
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
import org.eclipse.daanse.rolap.common.constraint.MemberConstraintWriter;
import org.eclipse.daanse.rolap.common.sql.SqlConstraintFactory;
import org.eclipse.daanse.rolap.common.sql.TupleConstraint;
import org.eclipse.daanse.olap.calc.base.compiler.EvaluatorSimplifier;
import org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations;
import org.eclipse.daanse.rolap.common.sqlbuild.JoinPlanner;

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

    /**
     * The rows of a dimension projected to the key paths of levels of different hierarchies, as EXISTING, Exists and
     * the narrowing of an axis under a member of another hierarchy ask: one {@code SELECT DISTINCT} of the key
     * columns over the table the hierarchies read, without the facts, under the key predicates of the members the
     * rows are narrowed to -- the rows of the dimension table, as SSAS reads them, not the facts. In the bound tree
     * a hierarchy's relation and its levels' key expressions stand on the same alias of the cube's use of it, so
     * the members are constrained as they are.
     *
     * <p>Hierarchies reading different sources share no rows and restrict nothing (SSAS has one row set per
     * dimension and knows no such case; Mondrian allowed a table per hierarchy), nor does a level without a plain
     * key (parent-child, ragged, a key of several columns) or a hierarchy read from the facts. A narrowing of more
     * members than {@code maxConstraints} is not written into the SQL but cut in memory, as the predicate of a
     * member set is written over-inclusively for members under different parents and the rows are cut by key path
     * afterwards anyway. The rows are kept with the member source until the hierarchy's members are forgotten.
     */
    @Override
    public Optional<DimensionRows> rowsOf(Cube cube, List<Level> levels,
            Map<Level, Set<Member>> among) {
        if (levels.isEmpty()) {
            return Optional.empty();
        }
        for (Level level : levels) {
            if (!Star.isCubeHierarchy(level.getHierarchy())) {
                return super.rowsOf(cube, levels, among);
            }
        }
        RelationalSource relation = null;
        List<List<Level>> keyPathLevels = new ArrayList<>(levels.size());
        Set<Hierarchy> hierarchies = new HashSet<>();
        for (Level level : levels) {
            if (level.isAll() || !hierarchies.add(level.getHierarchy())) {
                return Optional.empty();
            }
            RelationalSource own = Star.of(level.getHierarchy()).relation();
            if (own == null || (relation != null
                    && !DescribedRelations.sameRows(relation, own))) {
                return Optional.empty();
            }
            relation = own;
            List<Level> path = new ArrayList<>();
            for (Level l = level; l != null; l = l.getParentLevel()) {
                if (l.isAll()) {
                    continue;
                }
                StarLevelBinding binding = Star.of(l);
                if (!binding.isSimple() || binding.keyExp() == null) {
                    return Optional.empty();
                }
                path.add(0, l);
            }
            keyPathLevels.add(path);
        }
        // the narrowing: the members' key paths per level, in the order of the levels; an open level is null
        List<Set<List<Object>>> narrowed = new ArrayList<>(levels.size());
        List<List<Member>> narrowing = new ArrayList<>(levels.size());
        for (Level level : levels) {
            Set<Member> members = among.get(level);
            Set<List<Object>> keyPaths = new HashSet<>();
            List<Member> stored = new ArrayList<>();
            if (members != null) {
                for (Member member : members) {
                    List<Object> keyPath = keyPathOf(member);
                    if (keyPath != null) {
                        keyPaths.add(keyPath);
                        stored.add(member instanceof RuntimeMember r ? r.stored() : member);
                    }
                }
            }
            narrowed.add(keyPaths.isEmpty() ? null : keyPaths);
            narrowing.add(stored);
        }
        final RelationalSource from = relation;
        Set<List<List<Object>>> rows = family.memberSource().dimensionRows(levels, narrowed,
                () -> readRows(from, keyPathLevels, narrowing, narrowed));
        return Optional.of(new DimensionRows(rows,
                SqlCatalogReader::keyPathOf));
    }

    private Set<List<List<Object>>> readRows(RelationalSource relation, List<List<Level>> keyPathLevels,
            List<List<Member>> narrowing, List<Set<List<Object>>> narrowed) {
        SelectStatementBuilder query =
                SelectStatementBuilder.create();
        query.distinct(true);
        query.from(DescribedRelations.from(relation));
        List<SqlExpression> columns = new ArrayList<>();
        for (List<Level> path : keyPathLevels) {
            for (Level level : path) {
                SqlExpression column =
                        JoinPlanner.expressionFor(Star.of(level).keyExp());
                if (!columns.contains(column)) {
                    columns.add(column);
                    query.project(column, Star.of(level).internalType());
                }
            }
        }
        List<Predicate> where = new ArrayList<>();
        int maxConstraints = getContext().getConfig().maxConstraints();
        for (List<Member> members : narrowing) {
            if (members.isEmpty() || members.size() > maxConstraints) {
                continue;
            }
            MemberConstraintWriter.generateSingleValueInPredicatePure(
                    null, members, null, false, false, true).ifPresent(where::addAll);
        }
        if (!where.isEmpty()) {
            query.where(Predicates.and(where));
        }
        SelectStatement select = query.build();
        List<BestFitColumnType> types = select.projections().stream()
                .map(Projection::columnType).toList();
        int[][] at = new int[keyPathLevels.size()][];
        for (int i = 0; i < keyPathLevels.size(); i++) {
            at[i] = new int[keyPathLevels.get(i).size()];
            for (int k = 0; k < at[i].length; k++) {
                at[i][k] = columns.indexOf(JoinPlanner.expressionFor(
                        Star.of(keyPathLevels.get(i).get(k)).keyExp()));
            }
        }
        RelationalContext relational =
                RelationalContext.of(getContext());
        String sql = SqlRender.render(select, relational.getDialect()).sql();
        // the read runs as the engine's statements run -- logged, counted, cancelled with the query -- under the
        // query's execution, else the catalog's internal one
        ExecutionContext execution =
                RolapUtil.currentOrInternal(getCatalog()).createChild(
                        ExecutionMetadata.of("SqlCatalogReader.rowsOf",
                                "while reading the rows of " + keyPathLevels.get(0).get(0).getDimension().getUniqueName()
                                        + " for " + keyPathLevels.stream()
                                                .map(path -> path.get(path.size() - 1).getUniqueName()).toList(),
                                Execution.Purpose.TUPLES, 0),
                        Optional.empty());
        SqlStatement statement = RolapUtil
                .executeQuery(getContext(), sql, types, 0, 0, execution, -1, -1, null);
        try {
            List<SqlStatement.Accessor> accessors = statement.getAccessors();
            ResultSet resultSet = statement.getResultSet();
            Set<List<List<Object>>> rows = new LinkedHashSet<>();
            row: while (resultSet.next()) {
                List<List<Object>> row = new ArrayList<>(at.length);
                for (int i = 0; i < at.length; i++) {
                    List<Object> keyPath = new ArrayList<>(at[i].length);
                    for (int column : at[i]) {
                        Object value = accessors.get(column).get();
                        // keys as the member source makes them (StarMemberSource.key), so they equal the members'
                        keyPath.add(value == null ? MemberKeys.MISSING
                                : value);
                    }
                    if (narrowed.get(i) != null && !narrowed.get(i).contains(keyPath)) {
                        continue row;
                    }
                    row.add(List.copyOf(keyPath));
                }
                rows.add(List.copyOf(row));
            }
            return rows;
        } catch (SQLException e) {
            throw statement.handle(e);
        } finally {
            statement.close();
        }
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
