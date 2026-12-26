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
import org.eclipse.daanse.olap.common.ExecuteDurationUtil;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.element.MemberBase;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.olap.metadata.model.HierarchyDef;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Catalog;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.execution.Execution;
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
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;
import org.eclipse.daanse.rolap.common.RolapUtil;
import org.eclipse.daanse.rolap.common.SqlStatement;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.binding.StarLevelBinding;
import org.eclipse.daanse.rolap.common.sql.MemberChildrenConstraint;
import org.eclipse.daanse.rolap.common.sqlbuild.CountQueries;
import org.eclipse.daanse.rolap.common.sqlbuild.JoinPlanner;
import org.eclipse.daanse.rolap.common.sqlbuild.MemberSqlMapper;
import org.eclipse.daanse.rolap.common.sqlbuild.ParentChildQueries;
import org.eclipse.daanse.rolap.common.sqlbuild.QueryBuildContext;
import org.eclipse.daanse.rolap.common.sqlbuild.TupleSqlMapper;
import org.eclipse.daanse.rolap.common.sqlbuild.route.MemberChildrenRouter;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.sql.statement.api.model.Projection;
import org.eclipse.daanse.sql.statement.api.model.SelectStatement;
import org.eclipse.daanse.rolap.common.constraint.SqlContextConstraint;
import org.eclipse.daanse.rolap.common.RolapAggregationManager;
import org.eclipse.daanse.rolap.common.agg.AggregationManager;
import org.eclipse.daanse.rolap.common.aggmatcher.AggStar;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.olap.key.BitKey;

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
    private final Supplier<Catalog> catalog;
    // keyed by identity: two levels of different hierarchies can be equal by class and unique name (RolapLevel
    // equals), e.g. the Time of HR and the Time of Sales, and must not share rows
    private final Map<Level, List<PlacedMember>> levelRows =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final Map<Level, List<PlacedMember>> pcRoots =
            Collections.synchronizedMap(new IdentityHashMap<>());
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
    private final Map<ChildKey, List<PlacedMember>> childRows = new ConcurrentHashMap<>();
    /** A level by identity: two levels of different hierarchies can be equal by unique name (see levelRows). */
    private record Same(Level level) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Same s && s.level == level;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(level);
        }
    }
    /** The rows of a dimension read for some levels under a narrowing: by the shared levels and the key paths. */
    private record RowsKey(List<Same> levels, List<Set<List<Object>>> among) {
    }
    private final Map<RowsKey, Set<List<List<Object>>>> dimensionRows =
            new ConcurrentHashMap<>();
    private static final int MAX_DIMENSION_ROWS_ENTRIES = 10_000;
    private final AtomicInteger reads = new AtomicInteger();

    /** How many level reads went to the database (one per level of a shared hierarchy). */
    public int reads() {
        return reads.get();
    }

    public StarMemberSource(Context<?> context, Catalog catalog) {
        this(context, () -> catalog);
    }

    /** A source over a catalog that is still being bound: the binder's tree asks it once it stands. */
    public StarMemberSource(Context<?> context, Supplier<Catalog> catalog) {
        this.context = context;
        this.catalog = catalog;
    }

    /**
     * The rows of a dimension projected to the key paths of the levels under a narrowing (SqlCatalogReader.rowsOf),
     * read once per catalog for the shared levels and the narrowing and kept until the members of a hierarchy of
     * the levels are forgotten: the same (levels, context) is one statement, cold, and none, warm. {@code among}
     * has one entry per level, {@code null} for a level left open. Bounded by entries; the answers are small sets
     * of key paths.
     */
    public Set<List<List<Object>>> dimensionRows(List<? extends Level> levels,
            List<Set<List<Object>>> among, Supplier<Set<List<List<Object>>>> read) {
        List<Same> shared = new ArrayList<>(levels.size());
        for (Level level : levels) {
            shared.add(new Same(Star.of(level).sharedLevel()));
        }
        List<Set<List<Object>>> narrowing = new ArrayList<>(among.size());
        for (Set<List<Object>> set : among) {
            narrowing.add(set == null ? null : Set.copyOf(set));
        }
        RowsKey key = new RowsKey(List.copyOf(shared), Collections.unmodifiableList(narrowing));
        if (dimensionRows.size() >= MAX_DIMENSION_ROWS_ENTRIES) {
            dimensionRows.clear();
        }
        return dimensionRows.computeIfAbsent(key, k -> read.get());
    }

    /**
     * The levels of the shared hierarchy below the hierarchy: the keys its rows are kept under, so the cubes that use
     * one hierarchy read its rows once.
     */
    public Set<Level> sharedLevels(Hierarchy hierarchy) {
        Set<Level> shared = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Level level : Star.modelLevels(hierarchy)) {
            if (!level.isAll()) {
                shared.add(Star.of(level).sharedLevel());
            }
        }
        return shared;
    }

    /**
     * Forgets the rows read for the levels of the hierarchy, so the next question reads the database again: after a
     * member flush, and where no cube that uses the hierarchy keeps its members. The loaders above forget on their
     * own ({@code MemberLoader.forget}); without this they placed the rows kept here again.
     */
    public void forget(Hierarchy hierarchy) {
        Set<Level> shared = sharedLevels(hierarchy);
        shared.forEach(levelRows::remove);
        shared.forEach(pcRoots::remove);
        childRows.keySet().removeIf(key -> shared.contains(key.level()));
        dimensionRows.keySet().removeIf(key -> key.levels().stream().anyMatch(same -> shared.contains(same.level())));
    }

    @Override
    public List<MemberSpec> roots(HierarchyRef hierarchy, ContextHint hint, QueryContext queryContext) {
        Hierarchy h = hierarchy(hierarchy);
        Level first = Star.modelLevels(h).stream().filter(l -> !l.isAll()).findFirst().orElse(null);
        if (first == null) {
            return List.of();
        }
        if (first.isParentChild()) {
            if (!ContextHint.NONE.equals(hint)) {
                return List.of();
            }
            // the roots of a parent-child level are the rows without a parent
            return specs(pcRoots.computeIfAbsent(Star.of(first).sharedLevel(), shared -> read(ParentChildQueries.parentChildRootSql(first, true), List.of(first))));
        }
        return levelMembers(hierarchy.level(first.getName()), hint, queryContext)
                .map(placed -> placed.stream().map(PlacedMember::member).toList())
                .orElse(List.of());
    }

    @Override
    public Map<MemberRef, List<MemberSpec>> children(List<MemberRef> parents, ContextHint hint,
            QueryContext queryContext) {
        Map<MemberRef, List<MemberSpec>> result = new LinkedHashMap<>();
        Map<MemberRef, List<MemberSpec>> parentChild = parentChildChildren(parents, hint);
        for (MemberRef parent : parents) {
            Level level = level(parent.level());
            if (parentChild.containsKey(parent)) {
                result.put(parent, parentChild.get(parent));
                continue;
            }
            if (level.isParentChild()) {
                // the children of a parent-child member are the rows whose parent is its key, on the same level
                result.put(parent, !ContextHint.NONE.equals(hint) ? List.of()
                        : specs(read(ParentChildQueries.parentChildChildrenSql(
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
                            k -> read(MemberSqlMapper.childMemberSql(child,
                                    RolapUtil.isGroupByNeeded(child.getHierarchy(), Star.modelLevels(child.getHierarchy()),
                                            child.getDepth()),
                                    JoinPlanner.memberKeyConstraint(level, parent.keyPath())),
                                    List.of(child), parent.keyPath()))));
                }
            }
            result.put(parent, kids);
        }
        return result;
    }

    /**
     * The children of the parent-child members among the parents, in one read per level and chunk: the loader
     * asks for the children of every parent of one depth at once (MemberLoader.loadChildren), so a hierarchy
     * is read in as many reads as it has depths, not one per member. A parent whose key is missing is left to
     * the one-by-one read.
     */
    private Map<MemberRef, List<MemberSpec>> parentChildChildren(List<MemberRef> parents, ContextHint hint) {
        Map<MemberRef, List<MemberSpec>> answer = new LinkedHashMap<>();
        if (!ContextHint.NONE.equals(hint)) {
            return answer;
        }
        Map<Level, List<MemberRef>> byLevel = new LinkedHashMap<>();
        for (MemberRef parent : parents) {
            Level level = level(parent.level());
            if (level.isParentChild() && !MemberKeys.MISSING.equals(parent.key())) {
                byLevel.computeIfAbsent(level, l -> new ArrayList<>()).add(parent);
            }
        }
        for (Map.Entry<Level, List<MemberRef>> entry : byLevel.entrySet()) {
            Level level = entry.getKey();
            List<MemberRef> asked = entry.getValue();
            Map<Object, MemberRef> byKey = new LinkedHashMap<>();
            for (MemberRef parent : asked) {
                byKey.put(key(parent.key()), parent);
                answer.put(parent, new ArrayList<>());
            }
            List<Object> keys = new ArrayList<>(byKey.keySet());
            for (int from = 0; from < keys.size(); from += PARENT_CHUNK) {
                List<Object> chunk = keys.subList(from, Math.min(keys.size(), from + PARENT_CHUNK));
                Map<MemberSpec, Object> parentOf = new IdentityHashMap<>();
                List<PlacedMember> rows = read(ParentChildQueries
                        .parentChildChildrenOfSql(level, chunk, true), List.of(level), List.of(),
                        Star.of(level).parentExp().orElse(null), parentOf);
                for (PlacedMember row : rows) {
                    MemberRef parent = byKey.get(parentOf.get(row.member()));
                    if (parent != null) {
                        answer.get(parent).add(row.member());
                    }
                }
            }
        }
        return answer;
    }

    /**
     * The keys of the children of {@code parent} that the context constraint lets through -- the rows a
     * member reader reads for children under a slicer or NON EMPTY (SqlMemberSource.getMemberChildren with a
     * SqlContextConstraint), over the same route as the ROLAP tree's reader. Empty when the route builds no
     * SQL.
     */
    public Optional<Set<Object>> childKeys(Member parent,
            MemberChildrenConstraint constraint, List<Object> parentKeyPath) {
        Level child = parent.getLevel().getChildLevel();
        if (child == null) {
            return Optional.empty();
        }
        var route = MemberChildrenRouter.route(parent.getHierarchy(),
                parent, aggStarFor(parent, constraint), constraint);
        if (!(route instanceof MemberChildrenRouter.Route.Builder builder)) {
            return Optional.empty();
        }
        Set<Object> keys = new HashSet<>();
        for (PlacedMember row : read(builder.statement().get(), List.of(child), parentKeyPath)) {
            keys.add(row.member().key());
        }
        return Optional.of(keys);
    }

    /**
     * The aggregate table a children read under a context constraint reads instead of the fact table: the
     * levels the context constrains and the child level, the measure in context. None for a calculated
     * measure, a cube reading through groups, or aggregates switched off. Without it the read of a level's
     * children under NON EMPTY joins the fact table where an aggregate table holds the level.
     */
    private AggStar aggStarFor(Member parent,
            MemberChildrenConstraint constraint) {
        if (!(constraint instanceof SqlContextConstraint scc)
                || !context.getConfig().useAggregates()) {
            return null;
        }
        Evaluator evaluator = scc.getEvaluator();
        Cube cube = evaluator.getCube();
        if (Star.readsThroughGroups(cube)) {
            return null;
        }
        Member[] members = evaluator.getNonAllMembers();
        if (!Star.isBaseMeasure(members[0]) || Star.of(members[0]).starMeasure() == null) {
            return null;
        }
        Level childLevel = parent.getLevel().getChildLevel();
        var group = Star.groupOf(cube);
        RolapStar.Column column = Star.of(childLevel).starKeyColumn(group);
        CellRequest request =
                RolapAggregationManager.makeRequest(members);
        if (column == null || request == null) {
            return null;
        }
        RolapStar star = Star.of(cube).star();
        BitKey levelBitKey =
                BitKey.Factory.makeBitKey(star.getColumnCount());
        BitKey measureBitKey =
                BitKey.Factory.makeBitKey(star.getColumnCount());
        for (RolapStar.Column constrained : request.getConstrainedColumns()) {
            levelBitKey.set(constrained.getBitPosition());
        }
        levelBitKey.set(column.getBitPosition());
        measureBitKey.set(Star.of(members[0]).starMeasure().getBitPosition());
        return AggregationManager.findAgg(star, levelBitKey, measureBitKey,
                new boolean[] { false });
    }

    /** How many parents one read asks for: IN lists stay well below what databases accept. */
    private static final int PARENT_CHUNK = 500;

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
    public OptionalLong levelCardinality(LevelRef ref) {
        Level level = level(ref);
        // a count(*) branch for "depth == number of levels" would never run, as no level reaches it (the levels include
        // All): the distinct count is the one that runs, and the only one kept here
        SelectStatement select;
        if (QueryBuildContext.of(context).capabilities().fromQuery()
                && CountQueries.countSupports(level)) {
            select = CountQueries.levelMemberCountSql(level);
        } else {
            return OptionalLong.empty();
        }
        String sql = QueryBuildContext.of(context).build(() -> select).render().sql();
        ExecutionContext execution = execution(ExecutionMetadata.of("StarMemberSource.levelCardinality",
                "while counting the members of a level", Execution.Purpose.TUPLES, 0));
        SqlStatement statement = RolapUtil.executeQuery(context, sql, execution);
        try {
            ResultSet rows = statement.getResultSet();
            return rows.next() ? OptionalLong.of(rows.getLong(1)) : OptionalLong.empty();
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
        List<? extends Level> levels = Star.modelLevels(hierarchy).stream().filter(l -> !l.isAll()).toList();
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
                : MemberBase.nameOfKey(spec.key());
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
        return key == MemberKeys.MISSING ? Util.sqlNullValue : key;
    }

    private List<PlacedMember> read(SelectStatement select, List<Level> path) {
        return read(select, path, List.of());
    }

    /**
     * Reads the rows of a select over the given levels (root first); the last one is the members' level, the
     * key path of every member starts with {@code prefix} (the keys of the levels the select does not project).
     */
    private List<PlacedMember> read(SelectStatement select, List<Level> path, List<Object> prefix) {
        return read(select, path, prefix, null, null);
    }

    /**
     * As {@link #read(SelectStatement, List, List)}, and noting for every member read the value of the given parent
     * column (a parent-child read of several parents' children).
     */
    private List<PlacedMember> read(SelectStatement select, List<Level> path, List<Object> prefix,
            SqlExpression parentExp, Map<MemberSpec, Object> parentOf) {
        reads.incrementAndGet();
        int parentColumn = parentExp == null ? -1 : column(select, parentExp);
        Level target = path.get(path.size() - 1);
        StarLevelBinding binding = Star.of(target);
        // the builder projects each level's expressions; find a column by the expression it reads
        int[] keys = new int[path.size()];
        for (int i = 0; i < path.size(); i++) {
            // a read of one level in one column -- the collapsed aggregate read, which projects the aggregate table's
            // column of the level -- has its key there
            keys[i] = path.size() == 1 && select.projections().size() == 1
                    ? columnOr(select, Star.of(path.get(i)).keyExp(), 0)
                    : column(select, Star.of(path.get(i)).keyExp());
        }
        // the builders project an expression once: a name, caption or ordinal that is the key reads the key's column
        int keyColumn = keys[keys.length - 1];
        int name = binding.nameExp().map(e -> columnOr(select, e, keyColumn)).orElse(-1);
        int caption = binding.captionExp().map(e -> columnOr(select, e, keyColumn)).orElse(-1);
        // the order key is read from the database only under compareSiblingsByOrderKey, as ROLAP's SqlMemberSource and
        // Mondrian read it: without it the SQL ORDER BY orders the members and ORDERKEY compares the key
        boolean orderByKey = context.getConfig().compareSiblingsByOrderKey() && binding.ordinalExps().isEmpty();
        int order = binding.ordinalExps().isEmpty() || !context.getConfig().compareSiblingsByOrderKey() ? -1
                : columnOr(select, binding.ordinalExps().get(0), keyColumn);
        Map<String, Integer> properties = new LinkedHashMap<>();
        for (RolapProperty property : binding.starProperties()) {
            properties.put(property.getName(), columnOr(select, property.getExp(), keyColumn));
        }
        List<BestFitColumnType> types = select.projections().stream().map(Projection::columnType).toList();
        String sql = QueryBuildContext.of(context).build(() -> select).render().sql();
        ExecutionMetadata metadata = ExecutionMetadata.of("StarMemberSource.levelMembers",
                "while reading the members of a level", Execution.Purpose.TUPLES,
                0);
        ExecutionContext execution = execution(metadata);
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
                // under compareSiblingsByOrderKey a level without an ordinal column orders by its key, a NULL key as
                // the null value every NULL key shares (SqlMemberSource: setOrderKey(member, value)); without, the
                // order fell back to the place in the hierarchy (SteelWheels MONDRIAN-1197 under the bound tree)
                if (ordinal == null && orderByKey) {
                    Object rawKey = accessors.get(keyColumn).get();
                    ordinal = rawKey == null ? Util.sqlNullValue : rawKey;
                }
                MemberSpec spec = new MemberSpec(key,
                        // a name column holding NULL names the member by the null literal ("#null"), as
                        // RolapMemberBase.setProperty(NAME, null) does; a level hiding blank names hides it
                        name >= 0 ? (rawName == null ? RolapUtil.mdxNullLiteral() : rawName.toString())
                                : nameOfKey(binding, key),
                        caption >= 0 ? text(accessors.get(caption).get()) : null,
                        null, ordinal instanceof Comparable<?> c ? c : null, null, props);
                result.add(new PlacedMember(keyPath, spec));
                if (parentColumn >= 0) {
                    parentOf.put(spec, key(accessors.get(parentColumn).get()));
                }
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
        if (binding.keyDatatype() == Datatype.BOOLEAN) {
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
        Cube cube = catalog.get().getCubes().stream().filter(c -> c.getName().equals(ref.cube())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no cube " + ref.cube()));
        return cube.getHierarchies().stream()
                .filter(h -> h.getDimension().getName().equals(ref.dimension()) && describedName(h).equals(ref.hierarchy()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no hierarchy " + ref));
    }

    /**
     * The name a reference gives a hierarchy: the description's (RuntimeBinder makes the reference of
     * HierarchyDef.name()); an unnamed hierarchy under a renamed usage carries the usage's name at runtime.
     */
    private static String describedName(Hierarchy hierarchy) {
        return hierarchy instanceof RuntimeHierarchy bound
                && bound.binding() instanceof HierarchyDef def ? def.name()
                        : hierarchy.getName();
    }

    /**
     * The execution a read runs under: a child of the query's, or, for a read asked outside a query (a catalog's
     * reader, a client's metadata request), of an execution of the catalog's internal statement, as a ROLAP reader
     * takes its locus (Util.executionCatalogReader).
     */
    private ExecutionContext execution(ExecutionMetadata metadata) {
        ExecutionContext current = ExecutionContext.currentOrNull();
        if (current == null) {
            Connection internal = catalog.get().getInternalConnection();
            current = new ExecutionImpl(internal.getInternalStatement(),
                    ExecuteDurationUtil.executeDurationValue(internal.getContext()))
                    .asContext();
        }
        return current.createChild(metadata, Optional.empty());
    }

    private Level level(LevelRef ref) {
        return Star.modelLevels(hierarchy(ref.hierarchy())).stream().filter(l -> l.getName().equals(ref.level())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no level " + ref));
    }
}
