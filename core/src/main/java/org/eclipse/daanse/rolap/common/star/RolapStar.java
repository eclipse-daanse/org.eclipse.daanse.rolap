/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2001-2005 Julian Hyde
 * Copyright (C) 2005-2018 Hitachi Vantara and others
 * All Rights Reserved.
 *
 * jhyde, 12 August, 2001
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 */

package org.eclipse.daanse.rolap.common.star;

import java.util.Objects;
import java.util.Optional;
import org.eclipse.daanse.rolap.common.util.SqlExpressionResolver;

import static org.eclipse.daanse.rolap.common.util.JoinUtil.getLeftAlias;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.getRightAlias;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.left;
import static org.eclipse.daanse.rolap.common.util.JoinUtil.right;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.eclipse.daanse.rolap.mapping.model.database.source.InlineTableSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlSelectSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.sql.dialect.api.Dialect;
import org.eclipse.daanse.sql.model.type.BestFitColumnType;
import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.element.PropertyBase;
import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.olap.spi.SegmentIdentity;
import org.eclipse.daanse.rolap.aggregator.SqlNodeAggregator;
import org.eclipse.daanse.rolap.common.RolapAggregationManager;
import org.eclipse.daanse.rolap.common.RolapStatisticsCache;
import org.eclipse.daanse.rolap.common.Utils;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.rolap.common.agg.SegmentWithData;
import org.eclipse.daanse.rolap.common.aggmatcher.AggStar;
import org.eclipse.daanse.rolap.common.sql.QueryRecorder;
import org.eclipse.daanse.rolap.common.util.PojoUtil;
import org.eclipse.daanse.rolap.common.util.RelationUtil;
import org.eclipse.daanse.rolap.element.RolapBaseCubeMeasure;
import org.eclipse.daanse.rolap.element.RolapCatalog;
import org.eclipse.daanse.rolap.element.RolapCube;
import org.eclipse.daanse.rolap.element.RolapCubeLevel;
import org.eclipse.daanse.rolap.element.RolapLevel;
import org.eclipse.daanse.rolap.element.RolapProperty;
import org.eclipse.daanse.rolap.element.RolapStoredMeasure;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
/**
 * A RolapStar is a star schema. It is the means to read cell
 * values.
 *
 * todo: Move this class into a package that specializes in relational
 * aggregation, doesn't know anything about hierarchies etc.
 *
 * @author jhyde
 * @since 12 August, 2001
 */
public class RolapStar {
    private static final Logger LOGGER = LoggerFactory.getLogger(RolapStar.class);

    private final RolapCatalog catalog;

    private final RelationalContext<?> context;

    private final Table factTable;

    /**
     * Number of columns (column and columnName).
 */
    private int columnCount;

    /**
     * Keeps track of the columns across all tables. Should have
     * a number of elements equal to columnCount.
 */
    private final List<Column> columnList = new ArrayList<>();


    /**
     * Partially ordered list of AggStars associated with this RolapStar's fact
     * table.
 */
    // copy-on-write: the agg loader replaces the list wholesale, queries
    // iterate a stable snapshot
    private volatile List<AggStar> aggStars = List.of();


    // temporary model, should eventually use RolapStar.Table and
    // RolapStar.Column. Alias memory of getUniqueRelation: written only
    // during the single-threaded catalog build (RolapCubeHierarchy ctors)
    private final StarNetworkNode factNode;
    private final Map<String, StarNetworkNode> nodeLookup =
        new HashMap<>();

    private final RolapStatisticsCache statisticsCache;
    private final static String illegalLeftDeepJoin =
        "Left side of join must not be a join; daanse only supports right-deep joins.";

    /**
     * Creates a RolapStar. Please use
     * RolapCatalog.RolapStarRegistry#getOrCreateStar to create a
     * RolapStar.
 */
    protected RolapStar(
        final RolapCatalog catalog,
        final Context context,
        final RelationalSource fact)
    {
        this.catalog = catalog;
        this.context = RelationalContext.of(context);
        this.factTable = new RolapStar.Table(this, fact, null, null);

        // phase out and replace with Table, Column network
        this.factNode =
            new StarNetworkNode(null, null, null, null);

        this.statisticsCache = new RolapStatisticsCache(this);
    }

    /**
     * Retrieves the value of the cell identified by a cell request, if it
     * can be found in the local cache of the current statement (thread).
     *
     * If it is not in the local cache, returns null. The client's next
     * step will presumably be to request a segment that contains the cell
     * from the global cache, external cache, or by issuing a SQL statement.
     *
     * Returns {@link org.eclipse.daanse.olap.api.result.NullValue#INSTANCE}
     * if a segment contains the cell and the cell's value is null.
     *
     *
     * @param request Cell request
     *
     *
     * @return Cell value, or
     * {@link org.eclipse.daanse.olap.api.result.NullValue#INSTANCE} if the
     * cell value is null, or null if the cell is not in any segment in the
     * local cache.
 */
    public Object getCellFromCache(CellRequest request) {
        final Bar bar = bar();
        final List<SoftReference<SegmentWithData>> refs =
            bar.segmentRefs.get(request.getConstrainedColumnsBitKey());
        if (refs == null) {
            return null;
        }
        final SegmentIdentity identity = request.segmentIdentity();
        for (SegmentWithData segment : Util.GcIterator.over(refs)) {
            if (!segment.matches(identity, request.getMeasure())) {
                continue;
            }

            Object o = segment.getCellValue(request.getSingleValues());
            if (o != null) {
                // per-cell: only at TRACE, the finest audit dial
                if (BitKeyExplain.EXPLAIN.isTraceEnabled()) {
                    BitKeyExplain.EXPLAIN.trace(
                        "working store hit {} from segment {}",
                        BitKeyExplain.explain(request.getMappedCellValues()),
                        BitKeyExplain.explain(segment.getHeader()));
                }
                return o;
            }
        }
        // No segment contains the requested cell.
        return null;
    }

    /** This thread's working store; emptied when the cache generation moved. */
    private Bar bar() {
        final Bar bar = localBars.get();
        final long generation = cacheGeneration;
        if (bar.generation != generation) {
            bar.segmentRefs.clear();
            bar.generation = generation;
        }
        return bar;
    }

    /** Invalidates every thread's working store on its next access. */
    public void invalidateWorkingStores() {
        cacheGeneration++;
    }

    /** Empties only the calling thread's working store (per-query hygiene). */
    public void clearWorkingStore() {
        localBars.remove();
    }

    /** Registers a converted segment in this thread's working store. */
    public void register(SegmentWithData segment) {
        final List<SoftReference<SegmentWithData>> refs = bar().segmentRefs
            .computeIfAbsent(segment.getConstrainedColumnsBitKey(), k -> new ArrayList<>());
        for (SoftReference<SegmentWithData> ref : refs) {
            if (ref.get() == segment) {
                return;
            }
        }
        refs.add(new SoftReference<>(segment));
    }

    public RolapStatisticsCache getStatisticsCache() {
        return statisticsCache;
    }

    /**
     * DEBUG-PRINT SHIM: renders a plain-column {@code expression} to its quoted string. Producers
     * building executable SQL must use the node channel ({@code JoinPlanner.expressionFor}) —
     * the remaining callers are the diagnostic printers and the shrinking recorder string path.
     */
    public static String generateExprString(SqlExpression expression, Dialect dialect) {
        if(expression instanceof org.eclipse.daanse.rolap.element.RolapColumn col) {
            return dialect.quoteIdentifier(col.getTable(), col.getName());
        }
        if(expression != null) {
            // A computed expression must be emitted as a dialect-free node (resolved per dialect by the
            // renderer), not a pre-rendered string; reaching here means a producer passed a non-plain-column
            // expression.
            throw new IllegalStateException(
                "computed SQL expression must be a RawVariant node, not the removed legacy dialect-string path: "
                    + expression);
        }
        return null;
    }

    /**
     * The query working store of one thread: converted segments, grouped by
     * their constrained-columns bit key. Thread-local, so no locks; cleared
     * around every query execution and when the cache generation moves.
 */
    public static class Bar {
        private long generation;
        private final Map<BitKey, List<SoftReference<SegmentWithData>>> segmentRefs =
            new HashMap<>();
    }

    private final ThreadLocal<Bar> localBars = ThreadLocal.withInitial(Bar::new);

    /**
     * Bumped by the cache manager actor whenever the shared index drops or
     * replaces a header of this star (flush, external delete). Single
     * writer; working stores compare and discard, so a running query stops
     * serving flushed segments.
     */
    private volatile long cacheGeneration;

    private static class StarNetworkNode {
        private StarNetworkNode parent;
        private RelationalSource origRel;
        private String foreignKey;
        private String joinKey;

        private StarNetworkNode(
            StarNetworkNode parent,
            RelationalSource origRel,
            String foreignKey,
            String joinKey)
        {
            this.parent = parent;
            this.origRel = origRel;
            this.foreignKey = foreignKey;
            this.joinKey = joinKey;
        }

        private boolean isCompatible(
            StarNetworkNode compatibleParent,
            RelationalSource rel,
            String compatibleForeignKey,
            String compatibleJoinKey)
        {
            return parent == compatibleParent
                && origRel.getClass().equals(rel.getClass())
                && foreignKey.equals(compatibleForeignKey)
                && joinKey.equals(compatibleJoinKey);
        }
    }

    protected RelationalSource cloneRelation(
        RelationalSource rel,
        String possibleName)
    {
        if (rel instanceof TableSource tbl) {
        	String aliasOrName = tbl.getAlias() == null ? tbl.getTable().getName() : tbl.getAlias();
        	TableSource q = SourceFactory.eINSTANCE.createTableSource();
        	q.setAlias(possibleName);
        	q.setTable(PojoUtil.getPhysicalTable(tbl.getTable()));
        	q.getOptimizationHints().addAll(tableQueryOptimizationHints(tbl.getOptimizationHints()));
        	q.setSqlWhereExpression(sql(tbl.getSqlWhereExpression(), possibleName, aliasOrName));
        	return q;
        } else if (rel instanceof SqlSelectSource view) {
        	SqlSelectSource sqlSelectQuery = SourceFactory.eINSTANCE.createSqlSelectSource();
        	sqlSelectQuery.setAlias(possibleName);
        	sqlSelectQuery.setSql(view.getSql());
            return sqlSelectQuery;
        } else if (rel instanceof InlineTableSource inlineTable) {
        	InlineTableSource inlineTableQuery = SourceFactory.eINSTANCE.createInlineTableSource();
        	inlineTableQuery.setAlias(possibleName);
        	inlineTableQuery.setTable(PojoUtil.getInlineTable(inlineTable.getTable()));
            return inlineTableQuery;
        } else {
            throw new UnsupportedOperationException();
        }
    }

    protected org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement sql(org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement sql, String possibleName, String aliasOrName) {
        if (sql != null) {
            List<String> dialects = sql.getDialects();
            String statement = sql.getBody();
            org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement sqlStatement = SourceFactory.eINSTANCE.createSqlStatement();
            sqlStatement.setBody(statement != null ?
                    statement.replace(aliasOrName, possibleName) : null);
            sqlStatement.getDialects().addAll(dialects);
            return sqlStatement;
        }
        return null;
    }

    protected List<? extends org.eclipse.daanse.rolap.mapping.model.database.source.TableQueryOptimizationHint> tableQueryOptimizationHints(
            List<? extends org.eclipse.daanse.rolap.mapping.model.database.source.TableQueryOptimizationHint> optimizationHints
        ) {
            if (optimizationHints != null) {
                return optimizationHints;
            }
            return List.of();
    }

	/**
     * Generates a unique relational join to the fact table via re-aliasing
     * Relations
     *
     * currently called in the RolapCubeHierarchy constructor.  This should
     * eventually be phased out and replaced with RolapStar.Table and
     * RolapStar.Column references
     *
     * @param rel the relation needing uniqueness
     * @param factForeignKey the foreign key of the fact table
     * @param primaryKey the join key of the relation
     * @param primaryKeyTable the join table of the relation
     * @return if necessary a new relation that has been re-aliased
 */
    public RelationalSource getUniqueRelation(
        RelationalSource rel,
        String factForeignKey,
        String primaryKey,
        String primaryKeyTable)
    {
        return getUniqueRelation(
            factNode, rel, factForeignKey, primaryKey, primaryKeyTable);
    }

    private RelationalSource getUniqueRelation(
        StarNetworkNode parent,
        RelationalSource relOrJoin,
        String foreignKey,
        String joinKey,
        String joinKeyTable)
    {
        if (relOrJoin == null) {
            return null;
        } else if (!(relOrJoin instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource)
                   && relOrJoin instanceof RelationalSource rel) {
            int val = 0;
            String newAlias =
                joinKeyTable != null ? joinKeyTable : RelationUtil.getAlias(rel);
            while (true) {
                StarNetworkNode node = nodeLookup.get(newAlias);
                if (node == null) {
                    if (val != 0) {
                        rel = (RelationalSource)
                            cloneRelation(rel, newAlias);
                    }
                    node =
                        new StarNetworkNode(
                            parent, rel, foreignKey, joinKey);
                    nodeLookup.put(newAlias, node);
                    return rel;
                } else if (node.isCompatible(
                        parent, rel, foreignKey, joinKey))
                {
                    return node.origRel;
                }
                newAlias = new StringBuilder(RelationUtil.getAlias(rel)).append("_").append(++val).toString();
            }
        } else if (relOrJoin instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource join) {
            if (left(join) instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource) {
                throw new OlapRuntimeException(illegalLeftDeepJoin);
            }
            final RelationalSource left;
            final RelationalSource right;
            if (getLeftAlias(join).equals(joinKeyTable)) {
                // first manage left then right
                left =
                    getUniqueRelation(
                        parent, left(join), foreignKey,
                        joinKey, joinKeyTable);
                parent = nodeLookup.get(
                    RelationUtil.getAlias(((RelationalSource) left)));
                right =
                    getUniqueRelation(
                        parent, right(join), join.getLeft().getKey() != null ? join.getLeft().getKey().getName() : null,
                        join.getRight().getKey() != null ? join.getRight().getKey().getName() : null, getRightAlias(join));
            } else if (getRightAlias(join).equals(joinKeyTable)) {
                // right side must equal
                right =
                    getUniqueRelation(
                        parent, right(join), foreignKey,
                        joinKey, joinKeyTable);
                parent = nodeLookup.get(
                    RelationUtil.getAlias(((RelationalSource) right)));
                left =
                    getUniqueRelation(
                        parent, left(join), join.getRight().getKey() != null ? join.getRight().getKey().getName() : null,
                        join.getLeft().getKey() != null ? join.getLeft().getKey().getName() : null, getLeftAlias(join));
            } else {
                throw new OlapRuntimeException(
                    "failed to match primary key table to join tables");
            }

            if (left(join) != left || right(join) != right) {
                org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource joinNew = SourceFactory.eINSTANCE.createJoinSource();

                org.eclipse.daanse.rolap.mapping.model.database.source.JoinedQueryElement leftElement = SourceFactory.eINSTANCE.createJoinedQueryElement();
                leftElement.setAlias(left instanceof RelationalSource relation ? RelationUtil.getAlias(relation) : null);
                leftElement.setKey(PojoUtil.getColumn(join.getLeft().getKey()));
                leftElement.setSource(PojoUtil.copy(left));

                org.eclipse.daanse.rolap.mapping.model.database.source.JoinedQueryElement rightElement = SourceFactory.eINSTANCE.createJoinedQueryElement();
                rightElement.setAlias(right instanceof RelationalSource relation ? RelationUtil.getAlias(relation) : null);
                rightElement.setKey(PojoUtil.getColumn(join.getRight().getKey()));
                rightElement.setSource(PojoUtil.copy(right));
                
                joinNew.setLeft(leftElement);
                joinNew.setRight(rightElement);
                join=joinNew;
            }
            return join;
        }
        return null;
    }

    /**
     * Returns this RolapStar's column count. After a star has been created with
     * all of its columns, this is the number of columns in the star.
 */
    public int getColumnCount() {
        return columnCount;
    }

    /**
     * This is used by the {@link Column} constructor to get a unique id (per
     * its parent {@link RolapStar}).
 */
    private int nextColumnCount() {
        return columnCount++;
    }

    /**
     * Place holder in case in the future we wish to be able to
     * reload aggregates. In that case, if aggregates had already been loaded,
     * i.e., this star has some aggstars, then those aggstars are cleared.
 */
    public void prepareToLoadAggregates() {
        aggStars = List.of();
    }

    /**
     * Adds an {@link AggStar} to this star.
     *
     * Internally the AggStars are added in sort order, smallest row count
     * to biggest, so that the most efficient AggStar is encountered first;
     * ties do not matter.
 */
    public void addAggStar(AggStar aggStar) {
        // Add it before the first AggStar which is larger, if there is one.
        boolean chooseAggregateByVolume = catalog.getInternalConnection().getContext().getConfig().chooseAggregateByVolume();
        long size = aggStar.getSize(chooseAggregateByVolume);
        List<AggStar> next = new ArrayList<>(aggStars);
        int position = next.size();
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).getSize(chooseAggregateByVolume) >= size) {
                position = i;
                break;
            }
        }
        next.add(position, aggStar);
        aggStars = List.copyOf(next);
    }

    /**
     * Returns this RolapStar's aggregate table AggStars, ordered in ascending
     * order of size. The list is an immutable snapshot.
 */
    public List<AggStar> getAggStars() {
        return aggStars;
    }

    /**
     * Returns the fact table at the center of this RolapStar.
     *
     * @return fact table
 */
    public Table getFactTable() {
        return factTable;
    }

    /**
     * Creates an empty {@link QueryRecorder} for a query against this star (the accumulation
     * surface producers record onto).
 */
    public QueryRecorder newQueryRecorder() {
        return new QueryRecorder(
            context.getConfig().generateFormattedSql());
    }

    /**
     * Returns this RolapStar's SQL dialect.
 */
    public Dialect getDialect() {
        return context.getDialect();
    }




    /**
     * Returns the DataSource used to connect to the underlying DBMS.
     *
     * @return DataSource
 */
    public DataSource getDataSource() {
        return context.getDataSource();
    }


    /**
     * Returns the Context
     *
     * @return Context
 */
    public RelationalContext<?> getContext() {
        return context;
    }

    /**
     * Retrieves the {@link RolapStar.Measure} in which a measure is stored.
 */
    public static Measure getStarMeasure(Member member) {
        return org.eclipse.daanse.rolap.common.binding.Star.of(member).starMeasure();
    }

    /**
     * Retrieves a named column, returns null if not found.
 */
    public Column[] lookupColumns(String tableAlias, String columnName) {
        final Table table = factTable.findDescendant(tableAlias);
        return (table == null) ? null : table.lookupColumns(columnName);
    }

    /**
     * This is used by TestAggregationManager only.
 */
    public Column lookupColumn(String tableAlias, String columnName) {
        final Table table = factTable.findDescendant(tableAlias);
        return (table == null) ? null : table.lookupColumn(columnName);
    }

    public BitKey getBitKey(String[] tableAlias, String[] columnName) {
        BitKey bitKey = BitKey.Factory.makeBitKey(getColumnCount());
        Column starColumn;
        for (int i = 0; i < tableAlias.length; i ++) {
            starColumn = lookupColumn(tableAlias[i], columnName[i]);
            if (starColumn != null) {
                bitKey.set(starColumn.getBitPosition());
            }
        }
        return bitKey;
    }

    /**
     * Returns a list of all aliases used in this star.
 */
    public List<String> getAliasList() {
        List<String> aliasList = new ArrayList<>();
        if (factTable != null) {
            collectAliases(aliasList, factTable);
        }
        return aliasList;
    }

    /**
     * Finds all of the table aliases in a table and its children.
 */
    private static void collectAliases(List<String> aliasList, Table table) {
        aliasList.add(table.getAlias());
        for (Table child : table.children) {
            collectAliases(aliasList, child);
        }
    }

    /**
     * Collects all columns in this table and its children.
     * If joinColumn is specified, only considers child tables
     * joined by the given column.
 */
    public static void collectColumns(
        Collection<Column> columnList,
        Table table,
        org.eclipse.daanse.rolap.element.RolapColumn joinColumn)
    {
        if (joinColumn == null) {
            columnList.addAll(table.columnList);
        }
        for (Table child : table.children) {
            if (joinColumn == null
                || child.getJoinCondition().left.equals(joinColumn))
            {
                collectColumns(columnList, child, null);
            }
        }
    }

    /**
     * Adds a column to the star's list of all columns across all tables.
     *
     * @param c the column to add
 */
    private void addColumn(Column c) {
        columnList.add(c.getBitPosition(), c);
    }

    /**
     * Look up the column at the given bit position.
     *
     * @param bitPos bit position to look up
     * @return column at the given position
 */
    public Column getColumn(int bitPos) {
        return columnList.get(bitPos);
    }

    public RolapCatalog getCatalog() {
        return catalog;
    }

    @Override
	public String toString() {
        StringWriter sw = new StringWriter(256);
        PrintWriter pw = new PrintWriter(sw);
        print(pw, "", true);
        pw.flush();
        return sw.toString();
    }

    /**
     * Prints the state of this RolapStar
     *
     * @param pw Writer
     * @param prefix Prefix to print at the start of each line
     * @param structure Whether to print the structure of the star
 */
    public void print(PrintWriter pw, String prefix, boolean structure) {
        if (structure) {
            pw.print(prefix);
            pw.println("RolapStar:");
            String subprefix = new StringBuilder(prefix).append("  ").toString();
            factTable.print(pw, subprefix);

            for (AggStar aggStar : getAggStars()) {
                aggStar.print(pw, subprefix);
            }
        }
    }


    // -- Inner classes --------------------------------------------------------

    /**
     * A column in a star schema.
 */
    public static class Column {
        public static final Comparator<Column> COMPARATOR =
            new Comparator<>() {
                @Override
				public int compare(
                    Column object1,
                    Column object2)
                {
                    return Integer.compare(
                        object1.getBitPosition(),
                        object2.getBitPosition());
                }
        };

        private final Table table;
        private final SqlExpression expression;
        private final Datatype datatype;
        private final BestFitColumnType internalType;
        private final String name;

        /**
         * When a Column is a column, and not a Measure, the parent column
         * is the coloumn associated with next highest Level.
 */
        private final Column parentColumn;

        /**
         * This is used during both aggregate table recognition and aggregate
         * table generation. For multiple dimension usages, multiple shared
         * dimension or unshared dimension with the same column names,
         * this is used to disambiguate aggregate column names.
 */
        private final String usagePrefix;
        /**
         * This is only used in RolapAggregationManager and adds
         * non-constraining columns making the drill-through queries easier for
         * humans to understand.
 */
        private final Column nameColumn;

        private boolean isNameColumn;

        /** this has a unique value per star */
        private final int bitPosition;
        private String genericSqlCache;
        /**
         * The estimated cardinality of the column.
         * {@link Integer#MIN_VALUE} means unknown.
 */
        private AtomicLong approxCardinality = new AtomicLong(
            Long.MIN_VALUE);

        private Column(
            String name,
            Table table,
            RolapSqlExpression expression,
            Datatype datatype)
        {
            this(
                name, table, expression, datatype, null, null,
                null, null, Integer.MIN_VALUE, table.star.nextColumnCount());
        }

        private Column(
            String name,
            Table table,
            SqlExpression expression,
            Datatype datatype,
            BestFitColumnType internalType,
            Column nameColumn,
            Column parentColumn,
            String usagePrefix,
            int approxCardinality,
            int bitPosition)
        {
            this.name = name;
            this.table = table;
            this.expression = expression;
            assert expression == null
                || SqlExpressionResolver.genericSql(expression) != null;
            this.datatype = datatype;
            this.internalType = internalType;
            this.bitPosition = bitPosition;
            this.nameColumn = nameColumn;
            this.parentColumn = parentColumn;
            this.usagePrefix = usagePrefix;
            this.approxCardinality.set(approxCardinality);
            if (nameColumn != null) {
                nameColumn.isNameColumn = true;
            }
            if (table != null) {
                table.star.addColumn(this);
            }
        }

        /**
         * Fake column.
         *
         * @param datatype Datatype
 */
        protected Column(Datatype datatype)
        {
            this(
                null,
                null,
                null,
                datatype,
                null,
                null,
                null,
                null,
                Integer.MIN_VALUE,
                0);
        }

        @Override
		public boolean equals(Object obj) {
            if (! (obj instanceof RolapStar.Column other)) {
                return false;
            }
            // Note: both columns have to be from the same table
            // name may be null (fake columns)
            return
                other.table == this.table
                && Objects.equals(other.expression, this.expression)
                && other.datatype == this.datatype
                && Objects.equals(other.name, this.name);
        }

        @Override
		public int hashCode() {
            int h = Objects.hashCode(name);
            h = Util.hash(h, table);
            return h;
        }

        public String getName() {
            return name;
        }

        public int getBitPosition() {
            return bitPosition;
        }

        public RolapStar getStar() {
            return table.star;
        }

        public RolapStar.Table getTable() {
            return table;
        }


        public RolapStar.Column getNameColumn() {
            return nameColumn;
        }

        public RolapStar.Column getParentColumn() {
            return parentColumn;
        }

        public String getUsagePrefix() {
            return usagePrefix;
        }

        public boolean isNameColumn() {
            return isNameColumn;
        }

        public SqlExpression getExpression() {
            return expression;
        }

        /** Generic SQL of this column's expression; constant, computed once. */
        public String genericSql() {
            String sql = genericSqlCache;
            if (sql == null && expression != null) {
                sql = SqlExpressionResolver.genericSql(expression);
                genericSqlCache = sql;
            }
            return sql;
        }

        /**
         * Generates a SQL expression, which typically this looks like
         * this: <i>tableName</i>.<i>columnName</i>.
 */
        public String generateExprString(Dialect dialect) {
            return RolapStar.generateExprString(getExpression(), dialect);
        }

        /**
         * Get column cardinality from the schema cache if possible;
         * otherwise issue a select count(distinct) query to retrieve
         * the cardinality and stores it in the cache.
         *
         * @return the column cardinality.
 */
        public long getCardinality() {
            if (approxCardinality.get() < 0) {
                approxCardinality.set(
                    table.star.getStatisticsCache().getColumnCardinality(
                        table.relation, expression, approxCardinality.get()));
            }
            return approxCardinality.get();
        }


        @Override
		public String toString() {
            StringWriter sw = new StringWriter(256);
            PrintWriter pw = new PrintWriter(sw);
            print(pw, "");
            pw.flush();
            return sw.toString();
        }

        /**
         * Prints this column.
         *
         * @param pw Print writer
         * @param prefix Prefix to print first, such as spaces for indentation
 */
        public void print(PrintWriter pw, String prefix) {
            pw.print(prefix);
            pw.print(getName());
            pw.print(" (");
            pw.print(getBitPosition());
            pw.print("): ");
            // computed expressions have no dialect string; a printer must never throw
            pw.print(SqlExpressionResolver.describe(
                getExpression(), getTable().getStar().getDialect()));
        }

        public Datatype getDatatype() {
            return datatype;
        }

        public BestFitColumnType getInternalType() {
            return internalType;
        }
    }

    /**
     * Definition of a measure in a star schema.
     *
     * A measure is basically just a column; except that its
     * {@link #aggregator} defines how it is to be rolled up.
 */
    public static class Measure extends Column {
        private final String cubeName;
        private final Aggregator aggregator;

        public Measure(
            String name,
            String cubeName,
            Aggregator aggregator,
            Table table,
            RolapSqlExpression expression,
            Datatype datatype)
        {
            super(name, table, expression, datatype);
            this.cubeName = cubeName;
            this.aggregator = aggregator;
        }

        public Aggregator getAggregator() {
            return aggregator;
        }

        @Override
		public boolean equals(Object o) {
            if (! (o instanceof RolapStar.Measure that)) {
                return false;
            }
            if (!super.equals(that)) {
                return false;
            }
            // Measure names are only unique within their cube - and remember
            // that a given RolapStar can support multiple cubes if they have
            // the same fact table.
            if (!cubeName.equals(that.cubeName)) {
                return false;
            }
            // Note: both measure have to have the same aggregator
            return (that.aggregator == this.aggregator);
        }

        @Override
		public int hashCode() {
            int h = super.hashCode();
            h = Util.hash(h, aggregator);
            return h;
        }

        @Override
		public void print(PrintWriter pw, String prefix) {
            pw.print(prefix);
            pw.print(getName());
            pw.print(" (");
            pw.print(getBitPosition());
            pw.print("): ");
            // computed expressions have no dialect string; a printer must never throw
            String operand = getExpression() == null
                ? null
                : SqlExpressionResolver.describe(getExpression(), getTable().getStar().getDialect());
            pw.print(SqlNodeAggregator.describe(aggregator, operand));
        }

        public String getCubeName() {
            return cubeName;
        }
    }

    /**
     * Definition of a table in a star schema.
     *
     * A 'table' is defined by a
     * relational source so may, in fact, be a
     * view.
     *
     * Every table in the star schema except the fact table has a parent
     * table, and a condition which specifies how it is joined to its parent.
     * So the star schema is, in effect, a hierarchy with the fact table at
     * its root.
 */
    public static class Table {
        private final RolapStar star;
        private final RelationalSource relation;
        private final List<Column> columnList;
        private final Table parent;
        private List<Table> children;
        private final Condition joinCondition;
        private final String alias;

        private Table(
            RolapStar star,
            RelationalSource relation,
            Table parent,
            Condition joinCondition)
        {
            this.star = star;
            this.relation = relation;
            this.alias = chooseAlias();
            this.parent = parent;
            final AliasReplacer aliasReplacer =
                    new AliasReplacer(RelationUtil.getAlias(relation), this.alias);
            this.joinCondition = aliasReplacer.visit(joinCondition);
            if (this.joinCondition != null) {
                this.joinCondition.table = this;
            }
            this.columnList = new ArrayList<>();
            this.children = Collections.emptyList();
            Util.assertTrue((parent == null) == (joinCondition == null));
        }

        /**
         * Returns the condition by which a dimension table is connected to its
         * {@link #getParentTable() parent}; or null if this is the fact table.
 */
        public Condition getJoinCondition() {
            return joinCondition;
        }

        /**
         * Returns this table's parent table, or null if this is the fact table
         * (which is at the center of the star).
 */
        public Table getParentTable() {
            return parent;
        }

        private void addColumn(Column column) {
            columnList.add(column);
        }

        /**
         * Adds to a list all columns of this table or a child table
         * which are present in a given bitKey.
         *
         * Note: This method is slow, but that's acceptable because it is
         * only used for tracing. It would be more efficient to store an
         * array in the {@link RolapStar} mapping column ordinals to columns.
 */
        private void collectColumns(BitKey bitKey, List<Column> list) {
            for (Column column : getColumns()) {
                if (bitKey.get(column.getBitPosition())) {
                    list.add(column);
                }
            }
            for (Table table : getChildren()) {
                table.collectColumns(bitKey, list);
            }
        }

        /**
         * Returns an array of all columns in this star with a given name.
 */
        public Column[] lookupColumns(String columnName) {
            List<Column> l = new ArrayList<>();
            for (Column column : getColumns()) {
                if (column.getExpression() instanceof org.eclipse.daanse.rolap.element.RolapColumn columnExpr) {
                    if (Objects.equals(columnExpr.getName(), columnName)) {
                        l.add(column);
                    }
                } else if (column.getExpression() != null && column.getExpression().toString().equals(columnName))
                {
                    l.add(column);
                }
            }
            return l.toArray(Column[]::new);
        }

        public Column lookupColumn(String columnName) {
            for (Column column : getColumns()) {
                if (column.getExpression() instanceof org.eclipse.daanse.rolap.element.RolapColumn columnExpr) {
                    if (Objects.equals(columnExpr.getName(), columnName)) {
                        return column;
                    }
                } else if (column.getExpression() != null)
                {
                    if (column.getExpression().toString().equals(columnName)) {
                        return column;
                    }
                } else if (Objects.equals(column.getName(), columnName)) {
                    return column;
                }
            }
            return null;
        }

        /**
         * Given a Expression return a column with that expression
         * or null.
 */
        private Column lookupColumnByExpression(SqlExpression expr) {
            for (Column column : getColumns()) {
                if (column instanceof Measure) {
                    continue;
                }
                if (column.getExpression().equals(expr)) {
                    return column;
                }
            }
            return null;
        }

        private Column lookupColumnByExpression(SqlExpression expr, String name) {
            for (Column column : getColumns()) {
                if (column instanceof Measure) {
                    continue;
                }
                if (column.getNameColumn() != null &&  column.getNameColumn().getName().equals(name) && column.getExpression().equals(expr)) {
                    return column;
                }
            }
            return null;
        }

        /**
         * Look up a {@link Measure} by its name.
         * Returns null if not found.
 */
        public Measure lookupMeasureByName(String cubeName, String name) {
            // called per converted header: positive hits are memoized;
            // misses are not (a measure may still be added during build)
            String key = cubeName + '\u0000' + name;
            Measure cached = measuresByName.get(key);
            if (cached != null) {
                return cached;
            }
            for (Column column : getColumns()) {
                if (column instanceof Measure measure && measure.getName().equals(name)
                        && measure.getCubeName().equals(cubeName)) {
                        measuresByName.putIfAbsent(key, measure);
                        return measure;
                }
            }
            return null;
        }

        private final java.util.concurrent.ConcurrentHashMap<String, Measure> measuresByName =
            new java.util.concurrent.ConcurrentHashMap<>();

        public RolapStar getStar() {
            return star;
        }
        public RelationalSource getRelation() {
            return relation;
        }

        /** The relation the described one was made of, and that one. */
        private volatile Object[] described;

        /** The relation of this star table as the description has it, what FROMs are built from. */
        public org.eclipse.daanse.olap.metadata.relational.RelationalSource getDescribedRelation() {
            RelationalSource current = relation;
            Object[] known = described;
            if (known != null && known[0] == current) {
                return (org.eclipse.daanse.olap.metadata.relational.RelationalSource) known[1];
            }
            var made = getStar().getCatalog().describe(current);
            described = new Object[] { current, made };
            return made;
        }

        /** Chooses an alias which is unique within the star. */
        private String chooseAlias() {
            List<String> aliasList = star.getAliasList();
            for (int i = 0;; ++i) {
                String candidateAlias = RelationUtil.getAlias(relation);
                if (i > 0) {
                    candidateAlias += "_" + i;
                }
                if (!aliasList.contains(candidateAlias)) {
                    return candidateAlias;
                }
            }
        }

        public String getAlias() {
            return alias;
        }

        /**
         * Sometimes one need to get to the "real" name when the table has
         * been given an alias.
 */
        public String getTableName() {
            if (relation instanceof TableSource t) {
                return t.getTable().getName();
            } else {
                return null;
            }
        }

        public org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet getTable() {
            if (relation instanceof TableSource t) {
                return t.getTable();
            } else {
                return null;
            }
        }

        // makeMeasure, makeColumns and addJoin build the star from the element tree, on the ROLAP element types
        public void makeMeasure(RolapBaseCubeMeasure measure) {
          // the lock lives on the STAR: this mutates star-wide state (the
          // bit-position counter and the column list), and two tables of one
          // star would otherwise be different monitors
          synchronized (star) {
            // look up an equal measure before constructing one: the Column
            // constructor draws a bit position, which must stay unique; a
            // recreated cube maps to the existing star measure.
            for (Column column : getColumns()) {
                if (column instanceof Measure existing
                        && existing.getTable() == this
                        && Objects.equals(existing.getExpression(), measure.getDaanseDefExpression())
                        && existing.getDatatype() == measure.getDatatype()
                        && existing.getName().equals(measure.getName())
                        && existing.getCubeName().equals(measure.getCube().getName())
                        && existing.getAggregator() == measure.getAggregator()) {
                    measure.setStarMeasure(existing); // reverse mapping
                    return;
                }
            }
            RolapStar.Measure starMeasure = new RolapStar.Measure(
                measure.getName(),
                measure.getCube().getName(),
                measure.getAggregator(),
                this,
                measure.getDaanseDefExpression(),
                measure.getDatatype());
            measure.setStarMeasure(starMeasure); // reverse mapping
            addColumn(starMeasure);
          }
        }

        /**
         * This is only called by RolapCube. If the RolapLevel has a non-null
         * name expression then two columns will be made, otherwise only one.
         * Updates the RolapLevel to RolapStar.Column mapping associated with
         * this cube.
         *
         * @param cube Cube
         * @param level Level
         * @param parentColumn Parent column
 */
        public Column makeColumns(
            RolapCube cube,
            RolapCubeLevel level,
            Column parentColumn,
            String usagePrefix)
        {
          // star-wide state, same lock as makeMeasure
          synchronized (star) {
            return makeColumnsLocked(cube, level, parentColumn, usagePrefix);
          }
        }

        private Column makeColumnsLocked(
            RolapCube cube,
            RolapCubeLevel level,
            Column parentColumn,
            String usagePrefix)
        {
            Column nameColumn = null;
            if (level.getNameExp() != null) {
                // make a column for the name expression
                nameColumn = makeColumnForLevelExpr(
                    level,
                    level.getName(),
                    level.getNameExp(),
                    Datatype.VARCHAR,
                    null,
                    null,
                    null,
                    null);
            }

            // select the column's name depending upon whether or not a
            // "named" column, above, has been created.
            String name = (level.getNameExp() == null)
                ? level.getName()
                : new StringBuilder(level.getName()).append(" (Key)").toString();

            // The star column renders key-value literals with this datatype. A level may
            // declare a logical String type over a physically numeric key column (e.g.
            // type="String" on customer_id INTEGER); quoting the key values as strings
            // ('3') is invalid against the numeric column on strictly-typed dialects
            // (Derby: "Comparisons between INTEGER and CHAR not supported"), so prefer
            // the physical datatype for SQL generation when it is known and numeric.
            Datatype keyDatatype = level.getDatatype();
            Datatype physicalKeyDatatype = level.getKeyColumnPhysicalDatatype();
            if (keyDatatype == Datatype.VARCHAR
                    && physicalKeyDatatype != null && physicalKeyDatatype.isNumeric()) {
                keyDatatype = physicalKeyDatatype;
            }

            // If the nameColumn is not null, then it is associated with this
            // column.
            Column column = makeColumnForLevelExpr(
                level,
                name,
                level.getKeyExp(),
                keyDatatype,
                level.getInternalType(),
                nameColumn,
                parentColumn,
                usagePrefix);

            if (column != null) {
                level.setStarKeyColumn(column);
            }
            RolapProperty[] properties = level.getProperties();
            if (properties != null) {
                for (RolapProperty property : properties) {
                    Column propertyColumn = makeColumnForPropertyExpr(
                        property,
                        level,
                        property.getName(),
                        property.getExp(),
                        convertPropertyType(property.getType()),
                        level.getInternalType(),
                        nameColumn,
                        parentColumn,
                        usagePrefix);
                    property.setColumn(propertyColumn);
                }
            }

            return column;
        }

        private Datatype convertPropertyType(PropertyBase.Datatype type) {
            switch (type) {
                case TYPE_STRING:
                    return Datatype.VARCHAR;
                case TYPE_NUMERIC:
                    return Datatype.NUMERIC;
                case TYPE_INTEGER:
                    return Datatype.INTEGER;
                case TYPE_LONG:
                    return Datatype.INTEGER;
                case TYPE_BOOLEAN:
                	return Datatype.BOOLEAN;
                case TYPE_DATE:
                     return Datatype.DATE;
                case TYPE_TIME:
                     return Datatype.TIME;
                case TYPE_TIMESTAMP:
                     return Datatype.TIMESTAMP;
                case TYPE_OTHER:
                     return Datatype.VARCHAR;
                default:
                    return Datatype.VARCHAR;
            }
        }

        private Column makeColumnForLevelExpr(
            RolapLevel level,
            String name,
            SqlExpression expr,
            Datatype datatype,
            BestFitColumnType internalType,
            Column nameColumn,
            Column parentColumn,
            String usagePrefix)
        {
            Table table = this;
            if (expr instanceof org.eclipse.daanse.rolap.element.RolapColumn column) {
                String tableName = column.getTable();
                table = findAncestor(tableName);
                if (table == null) {
                    throw Util.newError(
                        new StringBuilder("Level '").append(level.getUniqueName())
                            .append("' of cube '")
                            .append(this)
                            .append("' is invalid: table '").append(tableName)
                            .append("' is not found in current scope")
                            .append(Util.NL)
                            .append(", star:")
                            .append(Util.NL)
                            .append(getStar()).toString());
                }
                RolapStar.AliasReplacer aliasReplacer =
                    new RolapStar.AliasReplacer(tableName, table.getAlias());
                expr = aliasReplacer.visit(expr);
            }
            // does the column already exist??
            Column c = null;
            if (nameColumn != null) {
                c = lookupColumnByExpression(expr, nameColumn.getName());
            } else {
            	c = lookupColumnByExpression(expr);
            }

            RolapStar.Column column;
            // Verify Column is not null and not the same as the
            // nameColumn created previously (bug 1438285)
            if (c != null && !c.equals(nameColumn)) {
                // Yes, well just reuse it
                // You might wonder why the column need be returned if it
                // already exists. Well, it might have been created for one
                // cube, but for another cube using the same fact table, it
                // still needs to be put into the cube level to column map.
                // Trust me, return null and a junit test fails.
                column = c;
            } else {
                // Make a new column and add it
                column = new RolapStar.Column(
                    name,
                    table,
                    expr,
                    datatype,
                    internalType,
                    nameColumn,
                    parentColumn,
                    usagePrefix,
                    level.getApproxRowCount(),
                    star.nextColumnCount());
                addColumn(column);
            }
            return column;
        }

        private Column makeColumnForPropertyExpr(
            RolapProperty property,
            RolapLevel level,
            String name,
            SqlExpression expr,
            Datatype datatype,
            BestFitColumnType internalType,
            Column nameColumn,
            Column parentColumn,
            String usagePrefix)
        {
            Table table = this;
            if (expr instanceof org.eclipse.daanse.rolap.element.RolapColumn column) {
                String tableName = column.getTable();
                table = findAncestor(tableName);
                if (table == null) {
                    throw Util.newError(
                        new StringBuilder("Level '").append(level.getUniqueName())
                            .append("' Property '").append(property.getName())
                            .append("' of cube '")
                            .append(this)
                            .append("' is invalid: table '").append(tableName)
                            .append("' is not found in current scope")
                            .append(Util.NL)
                            .append(", star:")
                            .append(Util.NL)
                            .append(getStar()).toString());
                }
                RolapStar.AliasReplacer aliasReplacer =
                    new RolapStar.AliasReplacer(tableName, table.getAlias());
                expr = aliasReplacer.visit(expr);
            }
            // does the column already exist??
            Column c = null;
            if (nameColumn != null) {
                c = lookupColumnByExpression(expr, nameColumn.getName());
            } else {
                c = lookupColumnByExpression(expr);
            }

            RolapStar.Column column;
            // Verify Column is not null and not the same as the
            // nameColumn created previously (bug 1438285)
            if (c != null && !c.equals(nameColumn)) {
                // Yes, well just reuse it
                // You might wonder why the column need be returned if it
                // already exists. Well, it might have been created for one
                // cube, but for another cube using the same fact table, it
                // still needs to be put into the cube level to column map.
                // Trust me, return null and a junit test fails.
                column = c;
            } else {
                // Make a new column and add it
                column = new RolapStar.Column(
                    name,
                    table,
                    expr,
                    datatype,
                    internalType,
                    nameColumn,
                    parentColumn,
                    usagePrefix,
                    level.getApproxRowCount(),
                    star.nextColumnCount());
                addColumn(column);
            }
            return column;
        }
        /**
         * Extends this 'leg' of the star by adding relation
         * joined by joinCondition. If the same expression is
         * already present, does not create it again. Stores the unaliased
         * table names to RolapStar.Table mapping associated with the
         * input cube.
 */
        public synchronized Table addJoin(
            RolapCube cube,
            RelationalSource relationOrJoin,
            RolapStar.Condition joinCondition)
        {
            if (relationOrJoin instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource join) {
                RolapStar.Table leftTable =
                    addJoin(cube, left(join), joinCondition);
                String leftAlias = getLeftAlias(join);
                if (leftAlias == null) {
                    // REVIEW: is cast to Relation valid?
                    leftAlias = RelationUtil.getAlias(((RelationalSource) left(join)));
                    if (leftAlias == null) {
                        throw Util.newError(
                            "missing leftKeyAlias in " + relationOrJoin);
                    }
                }
                assert leftTable.findAncestor(leftAlias) == leftTable;
                // switch to uniquified alias
                leftAlias = leftTable.getAlias();

                String rightAlias = getRightAlias(join);
                if (rightAlias == null) {
                    // the right relation of a join may be a join
                    // if so, we need to use the right relation join's
                    // left relation's alias.
                    if (right(join) instanceof org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource joinright) {
                        // REVIEW: is cast to Relation valid?
                        rightAlias =
                            RelationUtil.getAlias(((RelationalSource) left(joinright)));
                    } else {
                        // REVIEW: is cast to Relation valid?
                        rightAlias =
                            RelationUtil.getAlias(((RelationalSource) right(join)));
                    }
                    if (rightAlias == null) {
                        throw Util.newError(
                            "missing rightKeyAlias in " + relationOrJoin);
                    }
                }
                joinCondition = new RolapStar.Condition(
                    new org.eclipse.daanse.rolap.element.RolapColumn(leftAlias, join.getLeft().getKey() != null ? join.getLeft().getKey().getName() : null),
                    new org.eclipse.daanse.rolap.element.RolapColumn(rightAlias, join.getRight().getKey() != null ? join.getRight().getKey().getName() : null));
                return leftTable.addJoin(
                    cube, right(join), joinCondition);

            } else if (relationOrJoin != null) {
                RelationalSource relationInner = relationOrJoin;
                RolapStar.Table starTable =
                    findChild(relationInner, joinCondition);
                if (starTable == null) {
                    starTable = new RolapStar.Table(
                        star, relationInner, this, joinCondition);
                    if (this.children.isEmpty()) {
                        this.children = new ArrayList<>();
                    }
                    this.children.add(starTable);
                }
                return starTable;
            } else {
                throw Util.newInternal("bad relation type " + relationOrJoin);
            }
        }

        /**
         * Returns a child relation which maps onto a given relation, or null
         * if there is none.
 */
        public Table findChild(
        		RelationalSource relation,
            Condition joinCondition)
        {
            for (Table child : getChildren()) {
                if (Utils.equalsQuery(child.relation, relation)) {
                    Condition condition = joinCondition;
                    if (!Util.equalName(RelationUtil.getAlias(relation), child.alias)) {
                        // Make the two conditions comparable, by replacing
                        // occurrence of this table's alias with occurrences
                        // of the child's alias.
                        AliasReplacer aliasReplacer = new AliasReplacer(
                            RelationUtil.getAlias(relation), child.alias);
                        condition = aliasReplacer.visit(joinCondition);
                    }
                    if (child.joinCondition.equals(condition)) {
                        return child;
                    }
                }
            }
            return null;
        }

        /**
         * Returns a descendant with a given alias, or null if none found.
 */
        public Table findDescendant(String seekAlias) {
            if (getAlias().equals(seekAlias)) {
                return this;
            }
            for (Table child : getChildren()) {
                Table found = child.findDescendant(seekAlias);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }

        /**
         * Returns an ancestor with a given alias, or null if not found.
 */
        public Table findAncestor(String tableName) {
            for (Table t = this; t != null; t = t.parent) {
                if (RelationUtil.getAlias(t.relation).equals(tableName)) {
                    return t;
                }
            }
            return null;
        }

        public boolean equalsTableName(String tableName) {
            return (this.relation instanceof TableSource mt && mt.getTable().getName().equals(tableName));
        }

        /**
         * Adds this table to the FROM clause of a query, and also, if
         * joinToParent, any join condition.
         *
         * @param query Query to add to
         * @param failIfExists Pass in false if you might have already added
         *     the table before and if that happens you want to do nothing.
         * @param joinToParent Pass in true if you are constraining a cell
         *     calculation, false if you are retrieving members.
 */
        public void addToFrom(
            QueryRecorder query,
            boolean failIfExists,
            boolean joinToParent)
        {
            query.addFrom(getDescribedRelation(), alias, failIfExists);
            Util.assertTrue((parent == null) == (joinCondition == null));
            if (joinToParent) {
                if (parent != null) {
                    parent.addToFrom(query, failIfExists, joinToParent);
                }
                if (joinCondition != null) {
                    // Feed the structured join condition (dialect-free FromJoin edge → ANSI JOIN…ON), not a
                    // dialect-rendered WHERE string.
                    query.addWhere(joinCondition);
                }
            }
        }


        /**
         * Returns a list of child {@link Table}s.
 */
        public List<Table> getChildren() {
            return children;
        }

        /**
         * Returns a list of this table's {@link Column}s.
 */
        public List<Column> getColumns() {
            return columnList;
        }

        /**
         * Finds the child table of the fact table with the given columnName
         * used in its left join condition. This is used by the AggTableManager
         * while characterizing the fact table columns.
 */
        public RolapStar.Table findTableWithLeftJoinCondition(
            final String columnName)
        {
            for (Table child : getChildren()) {
                Condition condition = child.joinCondition;
                if (condition != null && condition.left instanceof org.eclipse.daanse.rolap.element.RolapColumn mcolumn && mcolumn.getName().equals(columnName)) {
                    return child;
                }
            }
            return null;
        }

        /**
         * This is used during aggregate table validation to make sure that the
         * mapping from for the aggregate join condition is valid. It returns
         * the child table with the matching left join condition.
 */
        public RolapStar.Table findTableWithLeftCondition(
            final RolapSqlExpression left)
        {
            for (Table child : getChildren()) {
                Condition condition = child.joinCondition;
                if (condition != null && condition.left instanceof org.eclipse.daanse.rolap.element.RolapColumn mcolumn && mcolumn.equals(left)) {
                    return child;
                }
            }
            return null;
        }

        /**
         * Note: I do not think that this is ever true.
 */
        public boolean isFunky() {
            return (relation == null);
        }

        @Override
		public boolean equals(Object obj) {
            if (!(obj instanceof Table other)) {
                return false;
            }
            return getAlias().equals(other.getAlias());
        }
        @Override
		public int hashCode() {
            return getAlias().hashCode();
        }

        @Override
		public String toString() {
            StringWriter sw = new StringWriter(256);
            PrintWriter pw = new PrintWriter(sw);
            print(pw, "");
            pw.flush();
            return sw.toString();
        }

        /**
         * Prints this table and its children.
 */
        public void print(PrintWriter pw, String prefix) {
            pw.print(prefix);
            pw.println("Table:");
            String subprefix = new StringBuilder(prefix).append("  ").toString();

            pw.print(subprefix);
            pw.print("alias=");
            pw.println(getAlias());

            if (this.relation != null) {
                pw.print(subprefix);
                pw.print("relation=");
                pw.println(relation);
            }

            pw.print(subprefix);
            pw.println("Columns:");
            String subsubprefix = new StringBuilder(subprefix).append("  ").toString();

            for (Column column : getColumns()) {
                column.print(pw, subsubprefix);
                pw.println();
            }

            if (this.joinCondition != null) {
                this.joinCondition.print(pw, subprefix);
            }
            for (Table child : getChildren()) {
                child.print(pw, subprefix);
            }
        }

    

    }

    public static class Condition {
        private static final Logger LOGGER = LoggerFactory.getLogger(Condition.class);

        private final SqlExpression left;
        private final SqlExpression right;
        // set in Table constructor
        Table table;

        public Condition(
                SqlExpression left,
                SqlExpression right)
        {
            assert left != null;
            assert right != null;

            if (!(left instanceof org.eclipse.daanse.rolap.element.RolapColumn)) {
                // TODO: Will this ever print?? if not then left should be
                // of type Column.
                LOGGER.debug("Condition.left NOT Column: {}", left.getClass().getName());
            }
            this.left = left;
            this.right = right;
        }
        public SqlExpression getLeft() {
            return left;
        }
        public SqlExpression getRight() {
            return right;
        }

        /** A join-condition side resolved to a query alias + column name (plain column case). */
        public record JoinColumn(String tableAlias, String columnName) {
        }

        /** The left side as a {@link JoinColumn} when it is a plain column reference, else empty. */
        public Optional<JoinColumn> leftColumn() {
            return asColumn(left);
        }

        /** The right side as a {@link JoinColumn} when it is a plain column reference, else empty. */
        public Optional<JoinColumn> rightColumn() {
            return asColumn(right);
        }

        private static Optional<JoinColumn> asColumn(SqlExpression expr) {
            if (expr instanceof org.eclipse.daanse.rolap.element.RolapColumn rc) {
                return Optional.of(new JoinColumn(rc.getTable(), rc.getName()));
            }
            return Optional.empty();
        }
        /** The {@code left = right} condition rendered with only a {@link Dialect}. */
        public String toString(Dialect dialect) {
            return new StringBuilder(RolapStar.generateExprString(left, dialect)).append(" = ")
                .append(RolapStar.generateExprString(right, dialect)).toString();
        }
        @Override
		public int hashCode() {
            return left.hashCode() ^ right.hashCode();
        }

        @Override
		public boolean equals(Object obj) {
            if (!(obj instanceof Condition that)) {
                return false;
            }
            return this.left.equals(that.left)
                && this.right.equals(that.right);
        }

        @Override
		public String toString() {
            StringWriter sw = new StringWriter(256);
            PrintWriter pw = new PrintWriter(sw);
            print(pw, "");
            pw.flush();
            return sw.toString();
        }

        /**
         * Prints this table and its children.
 */
        public void print(PrintWriter pw, String prefix) {
            Dialect dialect = table.star.getDialect();
            pw.print(prefix);
            pw.println("Condition:");
            String subprefix = new StringBuilder(prefix).append("  ").toString();

            pw.print(subprefix);
            pw.print("left=");
            // print the foreign key bit position if we can figure it out
            if (left instanceof org.eclipse.daanse.rolap.element.RolapColumn c) {
                Column col = table.star.getFactTable().lookupColumn(c.getName());
                if (col != null) {
                    pw.print(" (");
                    pw.print(col.getBitPosition());
                    pw.print(") ");
                }
             }
            // computed expressions have no dialect string; a printer must never throw
            pw.println(SqlExpressionResolver.describe(left, dialect));

            pw.print(subprefix);
            pw.print("right=");
            pw.println(SqlExpressionResolver.describe(right, dialect));
        }
    }

    /**
     * Creates a copy of an expression, everywhere replacing one alias
     * with another.
 */
    public static class AliasReplacer {
        private final String oldAlias;
        private final String newAlias;

        public AliasReplacer(String oldAlias, String newAlias) {
            this.oldAlias = oldAlias;
            this.newAlias = newAlias;
        }

        private Condition visit(Condition condition) {
            if (condition == null) {
                return null;
            }
            if (newAlias.equals(oldAlias)) {
                return condition;
            }
            return new Condition(
                visit(condition.left),
                visit(condition.right));
        }

        public SqlExpression visit(SqlExpression expression) {
            if (expression == null) {
                return null;
            }
            if (newAlias.equals(oldAlias)) {
                return expression;
            }
            if (expression instanceof org.eclipse.daanse.rolap.element.RolapColumn column) {
                return new org.eclipse.daanse.rolap.element.RolapColumn(visit(column.getTable()), column.getName());
            } else {
                throw Util.newInternal("need to implement " + expression);
            }
        }

        private String visit(String table) {
            return table.equals(oldAlias)
                ? newAlias
                : table;
        }
    }

    /**
     * Comparator to compare columns based on their name and table that contains them
 */
    public static class ColumnComparator implements Comparator<Column> {

        public static final ColumnComparator instance = new ColumnComparator();

        private ColumnComparator() {
        }

        /* Compares two columns by their names.
         * If the names of the columns do not differ,
         * compare the tables to which the columns belong
 */
        @Override
		public int compare(Column o1, Column o2) {
          int result = o1.getName().compareTo(o2.getName());
          if (result == 0) {
            result =
                o1.getTable().getAlias().compareTo(o2.getTable().getAlias());
          }
          return result;
        }
    }
}
