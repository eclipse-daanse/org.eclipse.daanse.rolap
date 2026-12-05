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
package org.eclipse.daanse.rolap.common.source;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.api.execution.ExecutionMetadata;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.provider.api.spi.ContextHint;
import org.eclipse.daanse.olap.provider.api.spi.HierarchyRef;
import org.eclipse.daanse.olap.provider.api.spi.LevelRef;
import org.eclipse.daanse.olap.provider.api.spi.MemberKeys;
import org.eclipse.daanse.olap.provider.api.spi.MemberRef;
import org.eclipse.daanse.olap.provider.api.spi.MemberSource;
import org.eclipse.daanse.olap.provider.api.spi.MemberSpec;
import org.eclipse.daanse.olap.provider.api.spi.QueryContext;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.SqlStatement;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.StarLevelBinding;
import org.eclipse.daanse.rolap.common.sqlbuild.JoinPlanner;
import org.eclipse.daanse.rolap.common.sqlbuild.QueryBuildContext;
import org.eclipse.daanse.rolap.common.sqlbuild.TupleSqlMapper;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.statement.api.model.Projection;
import org.eclipse.daanse.sql.statement.api.model.SelectStatement;

/**
 * The member source of the SQL family: members of a cube's hierarchies read from the star by the
 * family's own SELECT builders, handed to the shared member loader through the provider SPI.
 *
 * <p>It answers {@link #levelMembers} for the levels the builders read with one query (ragged ones included; hiding
 * a member is the binder's) under {@link ContextHint#NONE}; {@link #roots} and {@link #children} are taken from it, a
 * parent-child level reads its roots and children by its parent column. A context hint is declined (empty, or an
 * empty list) -- the rows of a constrained read are not the rows of the level.
 *
 * <p>The rows of a level, and the children of a parent, are cached per level of the shared hierarchy, as the member
 * reader caches the members of a shared hierarchy: the cubes that use a hierarchy read its rows once. The
 * children of a parent are read one parent a query (the reader's form) unless the level is known as a whole.
 */
public final class StarMemberSource implements MemberSource {

    private final Context<?> context;
    private final Catalog catalog;
    // keyed by identity: two levels of different hierarchies can be equal by class and unique name (RolapLevel
    // equals), e.g. the Time of HR and the Time of Sales, and must not share rows
    private final Map<Level, List<PlacedMember>> levelRows =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    private final Map<Level, List<PlacedMember>> pcRoots =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    /** The children read for one parent: by the (shared) child level and the parent's key path. */
    private record ChildKey(Level level, List<Object> parentKeyPath) {
        ChildKey {
            parentKeyPath = List.copyOf(parentKeyPath);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof ChildKey k && k.level == level && k.parentKeyPath.equals(parentKeyPath);
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(level) * 31 + parentKeyPath.hashCode();
        }
    }
    private final Map<ChildKey, List<PlacedMember>> childRows = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger reads = new java.util.concurrent.atomic.AtomicInteger();

    /** How many level reads went to the database (one per level of a shared hierarchy). */
    public int reads() {
        return reads.get();
    }

    public StarMemberSource(Context<?> context, Catalog catalog) {
        this.context = context;
        this.catalog = catalog;
    }

    @Override
    public List<MemberSpec> roots(HierarchyRef hierarchy, ContextHint hint, QueryContext queryContext) {
        Hierarchy h = hierarchy(hierarchy);
        Level first = h.getLevels().stream().filter(l -> !l.isAll()).findFirst().orElse(null);
        if (first == null) {
            return List.of();
        }
        if (first.isParentChild()) {
            if (!ContextHint.NONE.equals(hint)) {
                return List.of();
            }
            // the roots of a parent-child level are the rows without a parent
            return specs(pcRoots.computeIfAbsent(Star.of(first).sharedLevel(), shared -> read(org.eclipse.daanse.rolap.common.sqlbuild.ParentChildQueries.parentChildRootSql(first, true), List.of(first))));
        }
        return levelMembers(hierarchy.level(first.getName()), hint, queryContext)
                .map(placed -> placed.stream().map(PlacedMember::member).toList())
                .orElse(List.of());
    }

    @Override
    public Map<MemberRef, List<MemberSpec>> children(List<MemberRef> parents, ContextHint hint,
            QueryContext queryContext) {
        Map<MemberRef, List<MemberSpec>> result = new LinkedHashMap<>();
        for (MemberRef parent : parents) {
            Level level = level(parent.level());
            if (level.isParentChild()) {
                // the children of a parent-child member are the rows whose parent is its key, on the same level
                result.put(parent, !ContextHint.NONE.equals(hint) ? List.of()
                        : specs(read(org.eclipse.daanse.rolap.common.sqlbuild.ParentChildQueries.parentChildChildrenSql(
                                level, unmissing(parent.key()), true), List.of(level))));
                continue;
            }
            Level child = level.getChildLevel();
            List<MemberSpec> kids = new ArrayList<>();
            if (child != null && ContextHint.NONE.equals(hint)) {
                List<PlacedMember> known = levelRows.get(Star.of(child).sharedLevel());
                if (known != null) {
                    // the level was read as a whole already: its rows hold the children
                    for (PlacedMember p : known) {
                        if (p.parentKeyPath().equals(parent.keyPath())) {
                            kids.add(p.member());
                        }
                    }
                } else {
                    // the children of one parent, one query each, as the member reader reads them:
                    // WHERE the parent's key path up to its first unique level
                    kids.addAll(specs(childRows.computeIfAbsent(
                            new ChildKey(Star.of(child).sharedLevel(), parent.keyPath()),
                            k -> read(org.eclipse.daanse.rolap.common.sqlbuild.MemberSqlMapper.childMemberSql(child,
                                    RolapUtil.isGroupByNeeded(child.getHierarchy(), child.getHierarchy().getLevels(),
                                            child.getDepth()),
                                    JoinPlanner.memberKeyConstraint(level, parent.keyPath())),
                                    List.of(child), parent.keyPath()))));
                }
            }
            result.put(parent, kids);
        }
        return result;
    }

    @Override
    public Optional<List<PlacedMember>> levelMembers(LevelRef ref, ContextHint hint, QueryContext queryContext) {
        if (!ContextHint.NONE.equals(hint)) {
            return Optional.empty();
        }
        Level level = level(ref);
        List<Level> path = pathTo(level);
        for (Level l : path) {
            if (l.isParentChild()) {
                return Optional.empty();
            }
        }
        // one read per level of the shared hierarchy, for every cube that uses it
        return Optional.of(levelRows.computeIfAbsent(Star.of(level).sharedLevel(),
                shared -> read(TupleSqlMapper.levelMembersSql(level, true), path)));
    }

    /**
     * The number of members of a level, counted: the distinct count of the key path (SqlMemberSource.getMemberCount);
     * empty where the builders decline. An approximate row count of the catalog is the catalog reader's to apply,
     * as the member reader counts regardless.
     */
    @Override
    public java.util.OptionalLong levelCardinality(LevelRef ref) {
        Level level = level(ref);
        // SqlMemberSource.getMemberCount's test word for word: depth == number of levels, which a level of the
        // hierarchy never reaches -- the distinct count is the one that runs
        boolean bottom = level.getDepth() == level.getHierarchy().getLevels().size();
        SelectStatement select;
        if (bottom && org.eclipse.daanse.rolap.common.sqlbuild.CountQueries.leafCountSupports(level)) {
            select = org.eclipse.daanse.rolap.common.sqlbuild.CountQueries.leafCountSql(level);
        } else if (!bottom && QueryBuildContext.of(context).capabilities().fromQuery()
                && org.eclipse.daanse.rolap.common.sqlbuild.CountQueries.countSupports(level)) {
            select = org.eclipse.daanse.rolap.common.sqlbuild.CountQueries.levelMemberCountSql(level);
        } else {
            return java.util.OptionalLong.empty();
        }
        String sql = QueryBuildContext.of(context).build(() -> select).render().sql();
        ExecutionContext execution = ExecutionContext.current().createChild(
                ExecutionMetadata.of("StarMemberSource.levelCardinality", "while counting the members of a level",
                        org.eclipse.daanse.olap.api.execution.Execution.Purpose.TUPLES, 0),
                Optional.empty());
        SqlStatement statement = RolapUtil.executeQuery(context, sql, execution);
        try {
            ResultSet rows = statement.getResultSet();
            return rows.next() ? java.util.OptionalLong.of(rows.getLong(1)) : java.util.OptionalLong.empty();
        } catch (SQLException e) {
            throw statement.handle(e);
        } finally {
            statement.close();
        }
    }

    /**
     * The member with the given names from the root down, found level by level in the levels' rows; empty when a
     * name is not there or a level of the path is parent-child.
     */
    @Override
    public Optional<PlacedMember> byNamePath(HierarchyRef ref, List<String> namePath, QueryContext queryContext) {
        Hierarchy hierarchy = hierarchy(ref);
        List<? extends Level> levels = hierarchy.getLevels().stream().filter(l -> !l.isAll()).toList();
        if (namePath.isEmpty() || namePath.size() > levels.size()) {
            return Optional.empty();
        }
        List<Object> parentKeyPath = List.of();
        PlacedMember found = null;
        for (int i = 0; i < namePath.size(); i++) {
            Level level = levels.get(i);
            Optional<List<PlacedMember>> rows = levelMembers(ref.level(level.getName()), ContextHint.NONE, queryContext);
            if (rows.isEmpty()) {
                return Optional.empty();
            }
            found = null;
            for (PlacedMember row : rows.get()) {
                if (row.parentKeyPath().equals(parentKeyPath) && namePath.get(i).equals(nameOf(row.member()))) {
                    found = row;
                    break;
                }
            }
            if (found == null) {
                return Optional.empty();
            }
            List<Object> path = new ArrayList<>(found.parentKeyPath());
            path.add(found.member().key());
            parentKeyPath = path;
        }
        return Optional.of(found);
    }

    /**
     * The name a member is known by: its own, the null literal for the missing key (RolapUtil.mdxNullLiteral,
     * "#null"), or its key's (MemberBase.nameOfKey), as the reader names it.
     */
    private static String nameOf(MemberSpec spec) {
        if (spec.name() != null) {
            return spec.name();
        }
        return spec.key() == MemberKeys.MISSING ? RolapUtil.mdxNullLiteral()
                : org.eclipse.daanse.olap.element.MemberBase.nameOfKey(spec.key());
    }

    /** The non-all levels from the hierarchy's root down to the given one. */
    private static List<Level> pathTo(Level level) {
        List<Level> path = new ArrayList<>();
        for (Level l = level; l != null; l = l.getParentLevel()) {
            if (!l.isAll()) {
                path.add(0, l);
            }
        }
        return path;
    }

    private static List<MemberSpec> specs(List<PlacedMember> placed) {
        return placed.stream().map(PlacedMember::member).toList();
    }

    /** The missing key stands for the null key; the SQL compares the null key itself. */
    private static Object unmissing(Object key) {
        return key == MemberKeys.MISSING ? org.eclipse.daanse.olap.common.Util.sqlNullValue : key;
    }

    private List<PlacedMember> read(SelectStatement select, List<Level> path) {
        return read(select, path, List.of());
    }

    /**
     * Reads the rows of a select over the given levels (root first); the last one is the members' level, the
     * key path of every member starts with {@code prefix} (the keys of the levels the select does not project).
     */
    private List<PlacedMember> read(SelectStatement select, List<Level> path, List<Object> prefix) {
        reads.incrementAndGet();
        Level target = path.get(path.size() - 1);
        StarLevelBinding binding = Star.of(target);
        // the builder projects each level's expressions; find a column by the expression it reads
        int[] keys = new int[path.size()];
        for (int i = 0; i < path.size(); i++) {
            keys[i] = column(select, Star.of(path.get(i)).keyExp());
        }
        // the builders project an expression once: a name, caption or ordinal that is the key reads the key's column
        int keyColumn = keys[keys.length - 1];
        int name = binding.nameExp().map(e -> columnOr(select, e, keyColumn)).orElse(-1);
        int caption = binding.captionExp().map(e -> columnOr(select, e, keyColumn)).orElse(-1);
        int order = binding.ordinalExps().isEmpty() ? -1 : columnOr(select, binding.ordinalExps().get(0), keyColumn);
        Map<String, Integer> properties = new LinkedHashMap<>();
        for (RolapProperty property : binding.starProperties()) {
            properties.put(property.getName(), columnOr(select, property.getExp(), keyColumn));
        }
        List<BestFitColumnType> types = select.projections().stream().map(Projection::columnType).toList();
        String sql = QueryBuildContext.of(context).build(() -> select).render().sql();
        ExecutionContext execution = ExecutionContext.current().createChild(
                ExecutionMetadata.of("StarMemberSource.levelMembers", "while reading the members of a level",
                        org.eclipse.daanse.olap.api.execution.Execution.Purpose.TUPLES, 0),
                Optional.empty());
        SqlStatement statement = RolapUtil.executeQuery(context, sql, types, 0, 0, execution, -1, -1, null);
        try {
            List<SqlStatement.Accessor> accessors = statement.getAccessors();
            ResultSet rows = statement.getResultSet();
            List<PlacedMember> result = new ArrayList<>();
            while (rows.next()) {
                List<Object> keyPath = new ArrayList<>(prefix);
                for (int k : keys) {
                    keyPath.add(key(accessors.get(k).get()));
                }
                Object key = keyPath.remove(keyPath.size() - 1);
                Object rawName = name >= 0 ? accessors.get(name).get() : null;
                Map<String, Object> props = new LinkedHashMap<>();
                for (Map.Entry<String, Integer> p : properties.entrySet()) {
                    props.put(p.getKey(), accessors.get(p.getValue()).get());
                }
                Object ordinal = order >= 0 ? accessors.get(order).get() : null;
                MemberSpec spec = new MemberSpec(key,
                        name >= 0 ? (rawName == null ? null : rawName.toString()) : nameOfKey(binding, key),
                        caption >= 0 ? text(accessors.get(caption).get()) : null,
                        null, ordinal instanceof Comparable<?> c ? c : null, null, props);
                result.add(new PlacedMember(keyPath, spec));
            }
            return List.copyOf(bumpNullMember(result));
        } catch (SQLException e) {
            throw statement.handle(e);
        } finally {
            statement.close();
        }
    }

    /**
     * The name of a member without a name column, where the family knows better than the key's text: a BOOLEAN
     * level stored as a number (SMALLINT 0/1) names its members true/false (RolapMemberBase.keyToName). Otherwise
     * {@code null}: the binder names the member by its key (MemberBase.nameOfKey).
     */
    private static String nameOfKey(StarLevelBinding binding, Object key) {
        if (binding.keyDatatype() == org.eclipse.daanse.sql.model.type.Datatype.BOOLEAN) {
            if (key instanceof Boolean b) {
                return b ? "true" : "false";
            }
            if (key instanceof Number n) {
                return n.intValue() != 0 ? "true" : "false";
            }
        }
        return null;
    }

    /**
     * The reader's rule for the null member (SqlTupleReader.bumpNullMember, from Mondrian): when the LAST member
     * read has the null key, it moves to the front -- null first, also on a database that sorts nulls last. Only
     * the last one is looked at, as the reader does.
     */
    private static List<PlacedMember> bumpNullMember(List<PlacedMember> members) {
        if (!members.isEmpty() && members.get(members.size() - 1).member().key() == MemberKeys.MISSING) {
            members.add(0, members.remove(members.size() - 1));
        }
        return members;
    }

    /** A key read as null is the missing key ({@code #null}), as the member reader keeps it. */
    private static Object key(Object value) {
        return value == null ? MemberKeys.MISSING : value;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    /** The position of the column that reads the expression; the builder projects every level expression. */
    private static int column(SelectStatement select, SqlExpression expression) {
        int at = columnOr(select, expression, -1);
        if (at < 0) {
            throw new IllegalStateException("no column reads " + expression);
        }
        return at;
    }

    private static int columnOr(SelectStatement select, SqlExpression expression, int otherwise) {
        var node = JoinPlanner.expressionFor(expression);
        List<Projection> projections = select.projections();
        for (int i = 0; i < projections.size(); i++) {
            if (projections.get(i).expression().equals(node)) {
                return i;
            }
        }
        return otherwise;
    }

    private Hierarchy hierarchy(HierarchyRef ref) {
        Cube cube = catalog.getCubes().stream().filter(c -> c.getName().equals(ref.cube())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no cube " + ref.cube()));
        return cube.getHierarchies().stream()
                .filter(h -> h.getDimension().getName().equals(ref.dimension()) && h.getName().equals(ref.hierarchy()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no hierarchy " + ref));
    }

    private Level level(LevelRef ref) {
        return hierarchy(ref.hierarchy()).getLevels().stream().filter(l -> l.getName().equals(ref.level())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no level " + ref));
    }
}
