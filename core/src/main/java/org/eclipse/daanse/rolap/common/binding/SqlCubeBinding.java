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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.cache.CachePolicy;
import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.rolap.common.aggmatcher.ExplicitRules;
import org.eclipse.daanse.rolap.common.star.HierarchyUsage;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackTable;

/**
 * A cube's binding in the SQL family for the tree the binder builds: its star, the usages its
 * hierarchies join the star by, the columns of its closures, its aggregation rules. What {@code RolapCube} carries
 * for the ROLAP tree beside its elements.
 */
public final class SqlCubeBinding implements StarCubeBinding, org.eclipse.daanse.olap.runtime.RuntimeCube.CountsAtomicCells,
        org.eclipse.daanse.olap.runtime.RuntimeCube.WritesThrough {

    private final Cube cube;
    private final RolapStar star;
    private final boolean virtual;
    private final BitKey closureColumnBitKey;
    private final List<HierarchyUsage> usages = new ArrayList<>();
    private final List<Cube> baseCubes;
    private final Supplier<CatalogReader> rootReader;
    private Supplier<Optional<ExplicitRules.Group>> aggregationRules = Optional::empty;
    private ExplicitRules.Group aggGroup;
    private Optional<RolapWritebackTable> writebackTable = Optional.empty();
    private RolapStar.Measure factCount;

    public SqlCubeBinding(Cube cube, RolapStar star, boolean virtual, List<Cube> baseCubes,
            Supplier<CatalogReader> rootReader) {
        this.cube = cube;
        this.star = star;
        this.virtual = virtual;
        this.baseCubes = List.copyOf(baseCubes);
        this.rootReader = rootReader;
        this.closureColumnBitKey = star == null ? BitKey.Factory.makeBitKey(0)
                : BitKey.Factory.makeBitKey(star.getColumnCount());
    }

    public Cube cube() {
        return cube;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The cube's stored measure the binder made the fact count (the first plain count, else the hidden
     * {@code Fact Count} the description carries), as RolapCube.getAtomicCellCountMeasure answers.
     */
    @Override
    public Optional<org.eclipse.daanse.olap.api.element.Member> atomicCellCountMeasure() {
        if (factCount == null) {
            return Optional.empty();
        }
        for (org.eclipse.daanse.olap.api.element.Member measure : cube.getMeasures()) {
            if (Star.isStored(measure) && Star.of(measure).starMeasure() == factCount) {
                return Optional.of(measure);
            }
        }
        return Optional.empty();
    }

    /** The usages this cube's hierarchies join the star by, as the binder made them (RolapCube.createUsage). */
    public void addUsage(HierarchyUsage usage) {
        for (HierarchyUsage known : usages) {
            if (known.equals(usage)) {
                return; // a duplicate, as RolapCube.createUsage leaves it
            }
        }
        usages.add(usage);
    }

    /** The aggregation rules, made when first asked (RolapCube.getAggGroup). */
    public void aggregationRules(Supplier<Optional<ExplicitRules.Group>> rules) {
        this.aggregationRules = rules;
    }

    public void writebackTable(Optional<RolapWritebackTable> table) {
        this.writebackTable = table;
    }

    /** The star measure that counts the facts (RolapCube.factCountMeasure's star measure). */
    public void factCount(RolapStar.Measure measure) {
        this.factCount = measure;
    }

    public RolapStar.Measure factCount() {
        return factCount;
    }

    /** The bit of a closure's column in this cube's star (RolapCubeLevel.init). */
    public void closureColumn(int bitPosition) {
        closureColumnBitKey.set(bitPosition);
    }

    @Override
    public RolapStar star() {
        return star;
    }

    @Override
    public boolean isVirtual() {
        return virtual;
    }

    @Override
    public List<Cube> baseCubes() {
        return baseCubes;
    }

    @Override
    public BitKey closureColumnBitKey() {
        return closureColumnBitKey;
    }

    @Override
    public void clearCachedAggregations() {
        // per-query hygiene of the working store, only when caching is off (RolapCube.clearCachedAggregations)
        if (star != null && star.getContext().getConfig().disableCaching()) {
            star.clearWorkingStore();
        }
    }

    @Override
    public void clearWorkingStores() {
        // a virtual cube clears the stars of the cubes it draws from (RolapCube.clearCachedAggregations(true))
        if (star != null) {
            star.clearWorkingStore();
        }
        for (Cube base : baseCubes) {
            RolapStar baseStar = Star.of(base).star();
            if (baseStar != null) {
                baseStar.clearWorkingStore();
            }
        }
    }

    @Override
    public Hierarchy baseHierarchy(Hierarchy hierarchy) {
        // RolapCube.findBaseCubeHierarchy: the hierarchy of the same dimension and name in a base cube, this cube's
        // own for a cube with facts of its own
        List<Cube> cubes = virtual ? baseCubes : List.of(cube);
        for (Cube candidate : cubes) {
            for (Dimension dimension : candidate.getDimensions()) {
                if (!dimension.getName().equals(hierarchy.getDimension().getName())) {
                    continue;
                }
                for (Hierarchy own : dimension.getHierarchies()) {
                    if (own.getName().equals(hierarchy.getName())) {
                        return own;
                    }
                }
            }
        }
        return null;
    }

    @Override
    public CachePolicy cachePolicy() {
        return ((org.eclipse.daanse.olap.runtime.RuntimeCube) cube).cachePolicy();
    }

    @Override
    public boolean sessionRowsActive() {
        return sessionRowsActive;
    }

    private volatile boolean sessionRowsActive;
    private final org.eclipse.daanse.rolap.common.writeback.PendingFact pendingFact =
            new org.eclipse.daanse.rolap.common.writeback.PendingFact();
    private WritebackSupport writeback;

    /** What the catalog gives this binding to keep written values; set by the star binder. */
    public void writeback(WritebackSupport support) {
        this.writeback = support;
    }

    /**
     * {@inheritDoc}
     *
     * <p>As ROLAP's cube: a write has a scenario to belong to -- a hierarchy of the cube that names one, or a place
     * the catalog gave the cube for committed values. A virtual cube takes writes when a measure it shows does
     * (asked of the measures' own cubes).
     */
    @Override
    public boolean takesWrites() {
        if (virtual) {
            return cube.getMeasures().stream().anyMatch(m -> m instanceof org.eclipse.daanse.olap.api.element.Measure
                    measure && !m.isCalculated() && measure.takesWrites());
        }
        return cube.getHierarchies().stream().anyMatch(Hierarchy::isScenario) || writebackTable.isPresent();
    }

    /** {@inheritDoc} A cube with a writeback table: the column a client reads before it offers writeback. */
    @Override
    public boolean isWriteEnabled() {
        return !virtual && writebackTable.isPresent();
    }

    /**
     * {@inheritDoc}
     *
     * <p>ROLAP's bracket (RolapCube.withPendingRows) over the bound tree: the star is rebound over the writeback view
     * -- the fact's writeback columns, union all the writeback table, union all the session's rows -- and bound back
     * afterwards, under the cube's lock. Uncommitted rows are session-private: the veto is up for the bracket and the
     * native tuple lists are dropped at its end; a committed-only bracket is shared state and not vetoed.
     */
    @Override
    public <T> T withPendingRows(List<java.util.Map<String, java.util.Map.Entry<org.eclipse.daanse.olap.api.DataTypeJdbc,
            Object>>> sessionValues, Supplier<T> work) {
        if (!isWriteEnabled() || writeback == null) {
            return work.get();
        }
        org.eclipse.daanse.olap.metadata.relational.RelationalSource view = writebackView(
                org.eclipse.daanse.rolap.common.EnumConvertor.convertSessionValues(sessionValues));
        if (view == null) {
            return work.get();
        }
        boolean sessionPrivate = !sessionValues.isEmpty();
        Runnable[] restore = new Runnable[1];
        try {
            return pendingFact.run(() -> {
                if (sessionPrivate) {
                    sessionRowsActive = true;
                }
                restore[0] = writeback.rebindOver(cube, view);
            }, work, () -> {
                if (restore[0] != null) {
                    restore[0].run();
                }
                // lowered under the lock, as ROLAP lowers it inside its restore callback
                sessionRowsActive = false;
            });
        } finally {
            if (sessionPrivate) {
                writeback.flushNativeSetCaches();
            }
        }
    }

    /** The fact source the bracket reads: the writeback view over the cube's fact table, or null for none. */
    private org.eclipse.daanse.olap.metadata.relational.RelationalSource writebackView(
            List<java.util.Map<String, java.util.Map.Entry<org.eclipse.daanse.sql.model.type.Datatype, Object>>> rows) {
        if (!(((org.eclipse.daanse.olap.runtime.RuntimeCube) cube).binding()
                instanceof org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef def) || def.facts().isEmpty()) {
            return null;
        }
        org.eclipse.daanse.olap.metadata.relational.RelationalSource fact = def.facts().get().source();
        org.eclipse.daanse.sql.dialect.api.Dialect dialect = writeback.dialect();
        RolapWritebackTable table = writebackTable.get();
        String alias = org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations.alias(fact);
        if (fact instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table factTable) {
            String sql = org.eclipse.daanse.rolap.common.writeback.WritebackFactView.over(table,
                    factTable.table().schema().map(org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef::name)
                            .orElse(null),
                    factTable.table().name(), rows, dialect);
            return new org.eclipse.daanse.olap.metadata.relational.RelationalSource.SqlSelect(alias, List.of(
                    new org.eclipse.daanse.olap.metadata.relational.SqlStatement(List.of(dialect.name()), sql)));
        }
        if (fact instanceof org.eclipse.daanse.olap.metadata.relational.RelationalSource.SqlSelect select) {
            // a view fact keeps its bodies, each with the union tail appended (RolapCube.changeFact)
            String tail = org.eclipse.daanse.rolap.common.writeback.WritebackFactView.unionTail(dialect, table, rows);
            return new org.eclipse.daanse.olap.metadata.relational.RelationalSource.SqlSelect(select.givenAlias(),
                    select.sql().stream().map(statement -> new org.eclipse.daanse.olap.metadata.relational.SqlStatement(
                            statement.dialects(), statement.sql() + tail)).toList());
        }
        // an inline fact table: ROLAP turns it into a view first (convertInlineTableToRelation) -- not bound yet
        return null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>As ROLAP's cube: the rows go into the writeback table, then the cube's measures region is flushed so the next
     * read reloads; a failing flush only warns -- the rows are permanent, a retry would insert them twice.
     */
    @Override
    public void commit(List<java.util.Map<String, java.util.Map.Entry<org.eclipse.daanse.olap.api.DataTypeJdbc,
            Object>>> rows, String userId) {
        org.eclipse.daanse.olap.api.connection.Connection connection = writeback.internalConnection();
        org.eclipse.daanse.rolap.common.writeback.WritebackUtil.commit(cube, connection,
                org.eclipse.daanse.rolap.common.EnumConvertor.convertSessionValues(rows), userId);
        try {
            org.eclipse.daanse.olap.api.cache.CacheControl cacheControl = connection.getCacheControl(null);
            cacheControl.flush(cacheControl.createMeasuresRegion(cube));
        } catch (RuntimeException | Error e) {
            org.slf4j.LoggerFactory.getLogger(SqlCubeBinding.class).warn("post-commit cache flush failed; caches"
                    + " serve pre-writeback values until the next flush", e);
        }
    }

    @Override
    public List<java.util.Map<String, java.util.Map.Entry<org.eclipse.daanse.olap.api.DataTypeJdbc, Object>>>
            getAllocationValues(String measureName, Object newValue,
                    org.eclipse.daanse.olap.api.result.AllocationPolicy policy,
                    org.eclipse.daanse.olap.api.access.Role role) {
        return org.eclipse.daanse.rolap.common.writeback.WritebackUtil.getAllocationValues(cube, measureName, newValue,
                policy, role);
    }

    @Override
    public CatalogReader rootReader() {
        return rootReader.get();
    }

    @Override
    public synchronized Optional<ExplicitRules.Group> aggregationRules() {
        if (aggGroup == null) {
            aggGroup = aggregationRules.get().orElse(null);
        }
        return Optional.ofNullable(aggGroup);
    }

    @Override
    public HierarchyUsage[] usages(Hierarchy hierarchy) {
        // RolapCube.getUsages: by the usage's hierarchy name, dimension-qualified where the hierarchy is named
        String name = hierarchy.getName();
        if (!name.equals(hierarchy.getDimension().getName())) {
            name = hierarchy.getDimension().getName() + "." + name;
        }
        List<HierarchyUsage> found = new ArrayList<>();
        for (HierarchyUsage usage : usages) {
            if (usage.getHierarchyName().equals(name)) {
                found.add(usage);
            }
        }
        return found.toArray(new HierarchyUsage[0]);
    }

    @Override
    public Optional<RolapWritebackTable> writebackTable() {
        return writebackTable;
    }
}
