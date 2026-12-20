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
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.eclipse.daanse.olap.api.DataTypeJdbc;
import org.eclipse.daanse.olap.api.access.Role;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Measure;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.AllocationPolicy;
import org.eclipse.daanse.olap.cache.CachePolicy;
import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.SqlStatement;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.rolap.common.EnumConvertor;
import org.eclipse.daanse.rolap.common.aggmatcher.ExplicitRules;
import org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations;
import org.eclipse.daanse.olap.api.result.DrillThroughRows;
import org.eclipse.daanse.olap.runtime.RowsBehindCells;
import org.eclipse.daanse.rolap.common.result.SqlRowsBehind;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.writeback.PendingFact;
import org.eclipse.daanse.rolap.common.writeback.RolapWritebackTable;
import org.eclipse.daanse.rolap.common.writeback.WritebackFactView;
import org.eclipse.daanse.rolap.common.writeback.WritebackUtil;
import org.eclipse.daanse.sql.dialect.api.Dialect;
import org.eclipse.daanse.sql.model.type.Datatype;

import org.slf4j.LoggerFactory;

/**
 * A cube's binding in the SQL family for the tree the binder builds: its star, the usages its
 * hierarchies join the star by, the columns of its closures, its aggregation rules. What {@code RolapCube} carries
 * for the ROLAP tree beside its elements.
 */
public final class SqlCubeBinding implements StarCubeBinding, RuntimeCube.CountsAtomicCells,
        RuntimeCube.WritesThrough,
        RowsBehindCells {

    private final Cube cube;
    private final RolapStar star;
    private final BitKey closureColumnBitKey;
    private final List<SqlUsageBinding> usages = new ArrayList<>();
    private final Supplier<CatalogReader> rootReader;
    private Supplier<Optional<ExplicitRules.Group>> aggregationRules = Optional::empty;
    private ExplicitRules.Group aggGroup;
    private Optional<RolapWritebackTable> writebackTable = Optional.empty();
    private RolapStar.Measure factCount;

    /**
     * @param star the star of the cube's own facts; {@code null} for a cube folded from others, whose measures and
     *             columns are read in the stars of its groups
     */
    public SqlCubeBinding(Cube cube, RolapStar star, Supplier<CatalogReader> rootReader) {
        this.cube = cube;
        this.star = star;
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
    public Optional<Member> atomicCellCountMeasure() {
        if (factCount == null) {
            return Optional.empty();
        }
        for (Member measure : cube.getMeasures()) {
            if (Star.isStored(measure) && Star.of(measure).starMeasure() == factCount) {
                return Optional.of(measure);
            }
        }
        return Optional.empty();
    }

    /** The usages this cube's hierarchies join the star by, as the binder made them (RolapCube.createUsage). */
    public void addUsage(SqlUsageBinding usage) {
        for (SqlUsageBinding known : usages) {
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
        // a cube clears its star and the stars its groups read -- a cube folded from others those of the cubes it draws
        // from
        if (star != null) {
            star.clearWorkingStore();
        }
        for (Cube base : Star.factCubesOf(cube)) {
            RolapStar baseStar = Star.of(base).star();
            if (baseStar != null && baseStar != star) {
                baseStar.clearWorkingStore();
            }
        }
    }

    @Override
    public CachePolicy cachePolicy() {
        return ((RuntimeCube) cube).cachePolicy();
    }

    @Override
    public boolean sessionRowsActive() {
        return sessionRowsActive;
    }

    private volatile boolean sessionRowsActive;
    private final PendingFact pendingFact =
            new PendingFact();
    private WritebackSupport writeback;

    /** What the catalog gives this binding to keep written values; set by the star binder. */
    public void writeback(WritebackSupport support) {
        this.writeback = support;
    }
    /**
     * The SQL family writes rows into its writeback table, so a count beside the written measure counts them and an
     * average takes them in: values are taken in any group, as Mondrian does (Analysis Services takes them in groups of sums
     * only).
     */
    @Override
    public boolean takesWritesBeside(Measure nonSumming) {
        return true;
    }


    /**
     * {@inheritDoc}
     *
     * <p>As ROLAP's cube: a write has a scenario to belong to -- a hierarchy of the cube that names one, or a place
     * the catalog gave the cube for committed values. A cube without a star of its own -- one folded from others --
     * takes writes when a measure it shows does (asked of the measures' own cubes).
     */
    @Override
    public boolean takesWrites() {
        if (star == null) {
            return cube.getMeasures().stream().anyMatch(m -> m instanceof Measure
                    measure && !m.isCalculated() && measure.takesWrites());
        }
        return cube.getHierarchies().stream().anyMatch(Hierarchy::isScenario) || writebackTable.isPresent();
    }

    /** {@inheritDoc} A cube with a writeback table: the column a client reads before it offers writeback. */
    @Override
    public boolean isWriteEnabled() {
        return star != null && writebackTable.isPresent();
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
    public <T> T withPendingRows(List<Map<String, Map.Entry<DataTypeJdbc,
            Object>>> sessionValues, Supplier<T> work) {
        if (!isWriteEnabled() || writeback == null) {
            return work.get();
        }
        RelationalSource view = writebackView(
                EnumConvertor.convertSessionValues(sessionValues));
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
    private RelationalSource writebackView(
            List<Map<String, Map.Entry<Datatype, Object>>> rows) {
        if (!(((RuntimeCube) cube).binding()
                instanceof PhysicalCubeDef def) || def.facts().isEmpty()) {
            return null;
        }
        RelationalSource fact = def.facts().get().source();
        Dialect dialect = writeback.dialect();
        RolapWritebackTable table = writebackTable.get();
        String alias = DescribedRelations.alias(fact);
        if (fact instanceof RelationalSource.Table factTable) {
            String sql = WritebackFactView.over(table,
                    factTable.table().schema().map(DatabaseSchemaDef::name)
                            .orElse(null),
                    factTable.table().name(), rows, dialect);
            return new RelationalSource.SqlSelect(alias, List.of(
                    new SqlStatement(List.of(dialect.name()), sql)));
        }
        if (fact instanceof RelationalSource.SqlSelect select) {
            // a view fact keeps its bodies, each with the union tail appended (RolapCube.changeFact)
            String tail = WritebackFactView.unionTail(dialect, table, rows);
            return new RelationalSource.SqlSelect(select.givenAlias(),
                    select.sql().stream().map(statement -> new SqlStatement(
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
    public void commit(List<Map<String, Map.Entry<DataTypeJdbc,
            Object>>> rows, String userId) {
        Connection connection = writeback.internalConnection();
        WritebackUtil.commit(cube, connection,
                EnumConvertor.convertSessionValues(rows), userId);
        try {
            CacheControl cacheControl = connection.getCacheControl(null);
            cacheControl.flush(cacheControl.createMeasuresRegion(cube));
        } catch (RuntimeException | Error e) {
            LoggerFactory.getLogger(SqlCubeBinding.class).warn("post-commit cache flush failed; caches"
                    + " serve pre-writeback values until the next flush", e);
        }
    }

    @Override
    public List<Map<String, Map.Entry<DataTypeJdbc, Object>>>
            getAllocationValues(String measureName, Object newValue,
                    AllocationPolicy policy,
                    Role role) {
        return WritebackUtil.getAllocationValues(cube, measureName, newValue,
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
    public SqlUsageBinding[] usages(Hierarchy hierarchy) {
        // RolapCube.getUsages: by the usage's hierarchy name, dimension-qualified where the hierarchy is named
        String name = hierarchy.getName();
        if (!name.equals(hierarchy.getDimension().getName())) {
            name = hierarchy.getDimension().getName() + "." + name;
        }
        List<SqlUsageBinding> found = new ArrayList<>();
        for (SqlUsageBinding usage : usages) {
            if (usage.hierarchyName().equals(name)) {
                found.add(usage);
            }
        }
        return found.toArray(new SqlUsageBinding[0]);
    }

    @Override
    public Optional<RolapWritebackTable> writebackTable() {
        return writebackTable;
    }

    // ---- the rows behind a cell: the SQL family's drill-through, the same for every cube ----

    @Override
    public DrillThroughRows rows(Ask ask) {
        return SqlRowsBehind.INSTANCE.rows(ask);
    }

    @Override
    public int count(Ask ask) {
        return SqlRowsBehind.INSTANCE.count(ask);
    }

    @Override
    public String statement(Ask ask) {
        return SqlRowsBehind.INSTANCE.statement(ask);
    }
}
