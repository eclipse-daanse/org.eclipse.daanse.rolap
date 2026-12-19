/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (c) 2002-2017 Hitachi Vantara..  All rights reserved.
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
 *
 */


package org.eclipse.daanse.rolap.common;
import org.eclipse.daanse.rolap.common.agg.AggregationManager;
import org.eclipse.daanse.rolap.common.binding.Star;

import org.eclipse.daanse.olap.api.execution.Statement;
import org.eclipse.daanse.olap.runtime.RuntimeHierarchy;
import static org.eclipse.daanse.rolap.common.util.SqlExpressionResolver.genericSql;

import java.io.PrintWriter;
import java.text.MessageFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.LinkedHashSet;
import java.util.Set;

import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.cache.region.CellRegionShape;
import org.eclipse.daanse.olap.cache.region.CellRegionVisitor;
import org.eclipse.daanse.olap.cache.region.CrossjoinRegion;
import org.eclipse.daanse.olap.cache.region.EmptyRegion;
import org.eclipse.daanse.olap.cache.region.MemberRegion;
import org.eclipse.daanse.olap.cache.region.UnionRegion;
import org.eclipse.daanse.olap.api.cache.OlapSegmentCacheManager;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.common.ExecuteDurationUtil;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.olap.spi.SegmentColumn;
import org.eclipse.daanse.olap.util.ArraySortedSet;
import org.eclipse.daanse.rolap.common.connection.AbstractRolapConnection;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * Implementation of the {@link CacheControl} API.
 *
 * "Flush" means three different things here, by target:
 * cell regions ({@code flush(CellRegion)}) invalidate the segment
 * indexes AND wait (bounded by one {@link FlushDeadline} per operation)
 * on the external stores' removals; member sets
 * ({@code flush(MemberSet)}) only invalidate in-JVM member and native
 * tuple caches - no store I/O; {@code flushSchemaCache()} discards the
 * catalog pool wholesale.
 */
public class CacheControlImpl implements CacheControl {
    private final Connection connection;

    private final static String cacheFlushRegionMustContainMembers =
        "Region of cells to be flushed must contain measures.";
    private final static String cacheFlushCrossjoinDimensionsInCommon =
        "Cannot crossjoin cell regions which have dimensions in common. (Dimensionalities are {0}.)";
    private final static String cacheFlushUnionDimensionalityMismatch =
        "Cannot union cell regions of different dimensionalities. (Dimensionalities are ''{0}'', ''{1}''.)";

    /**
     * Creates a CacheControlImpl.
     *
     * @param connection Connection
     */
    public CacheControlImpl(Connection connection) {
        super();
        this.connection = connection;
    }

    // cell cache control
    @Override
	public CellRegion createMemberRegion(Member member, boolean descendants) {
        if (member == null) {
            throw new NullPointerException();
        }
        final ArrayList<Member> list = new ArrayList<>();
        list.add(member);
        return new MemberRegion(list, descendants);
    }

    @Override
	public CellRegion createMemberRegion(
        boolean lowerInclusive,
        Member lowerMember,
        boolean upperInclusive,
        Member upperMember,
        boolean descendants)
    {
        if (lowerMember == null) {
            lowerInclusive = false;
        }
        if (upperMember == null) {
            upperInclusive = false;
        }
        return new MemberRangeCellRegion(
            lowerMember, lowerInclusive,
            upperMember, upperInclusive,
            descendants);
    }

    @Override
	public CellRegion createCrossjoinRegion(CellRegion... regions) {
        if (regions == null || regions.length < 2) {
            throw new IllegalArgumentException("regions should be not null and regions.length should be >=2");
        }
        final HashSet<Dimension> set = new HashSet<>();
        final List<CellRegionShape> list = new ArrayList<>();
        for (CellRegion region : regions) {
            int prevSize = set.size();
            List<Dimension> dimensionality = region.getDimensionality();
            set.addAll(dimensionality);
            if (set.size() < prevSize + dimensionality.size()) {
                throw new OlapRuntimeException(
                    MessageFormat.format(cacheFlushCrossjoinDimensionsInCommon, getDimensionalityList(regions)));
            }

            flattenCrossjoin((CellRegionShape) region, list);
        }
        return new CrossjoinRegion(list);
    }

    // Returns e.g. "'[[Product]]', '[[Time], [Product]]'"
    private String getDimensionalityList(CellRegion[] regions) {
        StringBuilder buf = new StringBuilder();
        int k = 0;
        for (CellRegion region : regions) {
            if (k++ > 0) {
                buf.append(", ");
            }
            buf.append("'");
            buf.append(region.getDimensionality().toString());
            buf.append("'");
        }
        return buf.toString();
    }

    @Override
	public CellRegion createUnionRegion(CellRegion... regions)
    {
        if (regions == null) {
            throw new NullPointerException();
        }
        if (regions.length < 2) {
            throw new IllegalArgumentException();
        }
        final List<CellRegionShape> list = new ArrayList<>();
        for (CellRegion region : regions) {
            if (!region.getDimensionality().equals(
                    regions[0].getDimensionality()))
            {
                throw new OlapRuntimeException(MessageFormat.format(
                    cacheFlushUnionDimensionalityMismatch,
                        regions[0].getDimensionality().toString(),
                        region.getDimensionality().toString()));
            }
            list.add((CellRegionShape) region);
        }
        return new UnionRegion(list);
    }

    @Override
	public CellRegion createMeasuresRegion(Cube cube) {
        Dimension measuresDimension = null;
        for (Dimension dim : cube.getDimensions()) {
            if (dim.isMeasures()) {
                measuresDimension = dim;
                break;
            }
        }
        if (measuresDimension == null) {
            throw new OlapRuntimeException(
                "No measures dimension found for cube "
                + cube.getName());
        }
        final List<Member> measures =
            cube.getCatalogReader(null).withLocus().getLevelMembers(
                measuresDimension.getHierarchy().getLevels().getFirst(),
                false);
        if (measures.isEmpty()) {
            return new EmptyRegion();
        }
        return new MemberRegion(measures, false);
    }

    /**
     * One store-wait budget for a WHOLE flush operation. Previously every
     * store wait (the per-manager flush in AggregationManager) started a
     * fresh 30s deadline, so one flush waited
     * regions x cubes x union-parts x 2 managers against a hung store.
     */
    public static final class FlushDeadline {
        private final long deadlineNanos;

        private FlushDeadline(Duration budget) {
            this.deadlineNanos = System.nanoTime() + budget.toNanos();
        }

        /** Default budget for one operation. */
        public static FlushDeadline standard() {
            return new FlushDeadline(Duration.ofSeconds(30));
        }

        /** At least one nanosecond, so bounded waits never block forever. */
        public long remainingNanos() {
            return Math.max(1L, deadlineNanos - System.nanoTime());
        }
    }

    @Override
	public void flush(final CellRegion region) {
        // Create ExecutionImpl for flush operation
        final Statement statement = connection.getInternalStatement();
        final ExecutionImpl execution = new ExecutionImpl(statement,
            ExecuteDurationUtil.executeDurationValue(connection.getContext()));

        ExecutionContext.where(execution.asContext(), () -> {
            flushInternal(region, FlushDeadline.standard());
        });
    }

    /** As {@link #flush(CellRegion)}, under a caller-owned budget. */
    private void flushWithDeadline(final CellRegion region, FlushDeadline deadline) {
        final Statement statement = connection.getInternalStatement();
        final ExecutionImpl execution = new ExecutionImpl(statement,
            ExecuteDurationUtil.executeDurationValue(connection.getContext()));
        ExecutionContext.where(execution.asContext(), () -> {
            flushInternal(region, deadline);
        });
    }

    private void flushInternal(CellRegion region, FlushDeadline deadline) {
        if (region instanceof EmptyRegion) {
            return;
        }
        final List<Dimension> dimensionality = region.getDimensionality();
        boolean found = false;
        for (Dimension dimension : dimensionality) {
            if (dimension.isMeasures()) {
                found = true;
                break;
            }
        }
        if (!found) {
            throw new OlapRuntimeException(cacheFlushRegionMustContainMembers);
        }
        final UnionRegion union = normalize((CellRegionShape) region);
        for (CellRegionShape cellRegion : union.getRegions()) {
            // Figure out the bits.
            flushNonUnion(cellRegion, deadline);
        }
        // fact-derived tuple lists (NON EMPTY crossjoins, HAVING filters,
        // TopCount orderings) are stale once cells changed: a cell flush
        // reaches the native tuple caches too - AFTER the region flush,
        // and here in flushInternal so every entry point (XMLA Refresh,
        // writeback COMMIT, admin flush) passes it. Conservative full
        // clear; a native read still in flight can republish a pre-flush
        // list into the cleared cache - accepted, same as the loader's
        // rollup-overwrite window.
        if (connection instanceof AbstractRolapConnection rolapConnection) {
            rolapConnection.sqlCatalog().nativeRegistry().flushNativeSetCaches();
        }
    }

    /**
     * Flushes a list of cell regions.
     *
     * @param cellRegionList List of cell regions
     */
    protected void flushRegionList(List<CellRegion> cellRegionList) {
        // ONE budget for the whole list: fresh per-call deadlines
        // multiplied the wait by the region and cube count
        flushRegionList(cellRegionList, FlushDeadline.standard());
    }

    private void flushRegionList(List<CellRegion> cellRegionList, FlushDeadline deadline) {
        final CellRegion cellRegion;
        switch (cellRegionList.size()) {
        case 0:
            return;
        case 1:
            cellRegion = cellRegionList.getFirst();
            break;
        default:
            final CellRegion[] cellRegions =
                cellRegionList.toArray(CellRegion[]::new);
            cellRegion = createUnionRegion(cellRegions);
            break;
        }
        if (!containsMeasures(cellRegion)) {
            for (Cube cube : ((AbstractRolapConnection)connection).getCatalog().getCubes()) {
                flushWithDeadline(
                    createCrossjoinRegion(
                        createMeasuresRegion(cube),
                        cellRegion),
                    deadline);
            }
        } else {
            flushWithDeadline(cellRegion, deadline);
        }
    }

    private boolean containsMeasures(CellRegion cellRegion) {
        final List<Dimension> dimensionList = cellRegion.getDimensionality();
        for (Dimension dimension : dimensionList) {
            if (dimension.isMeasures()) {
                return true;
            }
        }
        return false;
    }

    @Override
	public void trace(String message) {
        // ignore message
    }

    @Override
	public boolean isTraceEnabled() {
        return false;
    }

    @Override
	public void flushSchemaCache() {
    	connection.getContext().getCatalogCache().clear();
        // In some cases, the request might originate from a reference
        // to the schema which isn't in the pool anymore. We must also call
        // the cleanup procedure on the current connection.
        if (connection != null
            && connection.getCatalog() != null)
        {
            ((AbstractRolapConnection)connection).sqlCatalog().finalCleanUp();
        }
    }


    protected void flushNonUnion(CellRegion region, FlushDeadline deadline) {
        throw new UnsupportedOperationException();
    }

    /**
     * Normalizes a CellRegion into a union of crossjoins of member regions.
     *
     * @param region Region
     * @return normalized region
     */
    public UnionRegion normalize(CellRegionShape region) {
        // Search for Union within a Crossjoin.
        //   Crossjoin(a1, a2, Union(r1, r2, r3), a4)
        // becomes
        //   Union(
        //     Crossjoin(a1, a2, r1, a4),
        //     Crossjoin(a1, a2, r2, a4),
        //     Crossjoin(a1, a2, r3, a4))

        // First, decompose into a flat list of non-union regions.
        List<CellRegionShape> nonUnionList = new LinkedList<>();
        flattenUnion(region, nonUnionList);

        for (int i = 0; i < nonUnionList.size(); i++) {
            while (true) {
                CellRegionShape nonUnionRegion = nonUnionList.get(i);
                UnionRegion firstUnion = findFirstUnion(nonUnionRegion);
                if (firstUnion == null) {
                    break;
                }
                List<CellRegionShape> list = new ArrayList<>();
                for (CellRegionShape unionComponent : firstUnion.getRegions()) {
                    // For each unionComponent in (r1, r2, r3),
                    // create Crossjoin(a1, a2, r1, a4).
                    CellRegionShape cj =
                        copyReplacing(
                            nonUnionRegion,
                            firstUnion,
                            unionComponent);
                    list.add(cj);
                }
                // Replace one element which contained a union with several
                // which contain one fewer union. (Double-linked list helps
                // here.)
                nonUnionList.remove(i);
                nonUnionList.addAll(i, list);
            }
        }
        return new UnionRegion(nonUnionList);
    }

    private CellRegionShape copyReplacing(
        CellRegionShape region,
        CellRegionShape seek,
        CellRegionShape replacement)
    {
        if (region == seek) {
            return replacement;
        }
        if (region instanceof UnionRegion union) {
            List<CellRegionShape> list = new ArrayList<>();
            for (CellRegionShape child : union.getRegions()) {
                list.add(copyReplacing(child, seek, replacement));
            }
            return new UnionRegion(list);
        }
        if (region instanceof CrossjoinRegion crossjoin) {
            List<CellRegionShape> list = new ArrayList<>();
            for (CellRegionShape child : crossjoin.getComponents()) {
                list.add(copyReplacing(child, seek, replacement));
            }
            return new CrossjoinRegion(list);
        }
        // This region is atomic, and since regions are immutable we don't need
        // to clone.
        return region;
    }

    /**
     * Flatten a region into a list of regions none of which are unions.
     *
     * @param region Cell region
     * @param list Target list
     */
    private void flattenUnion(
        CellRegionShape region,
        List<CellRegionShape> list)
    {
        if (region instanceof UnionRegion union) {
            for (CellRegionShape region1 : union.getRegions()) {
                flattenUnion(region1, list);
            }
        } else {
            list.add(region);
        }
    }

    /**
     * Flattens a region into a list of regions none of which are unions.
     *
     * @param region Cell region
     * @param list Target list
     */
    private void flattenCrossjoin(
        CellRegionShape region,
        List<CellRegionShape> list)
    {
        if (region instanceof CrossjoinRegion crossjoin) {
            for (CellRegionShape component : crossjoin.getComponents()) {
                flattenCrossjoin(component, list);
            }
        } else {
            list.add(region);
        }
    }

    private UnionRegion findFirstUnion(CellRegion region) {
        final CellRegionVisitor visitor =
            new CellRegionVisitorImpl() {
                @Override
				public void visit(UnionRegion region) {
                    throw new FoundOne(region);
                }
            };
        try {
            ((CellRegionShape) region).accept(visitor);
            return null;
        } catch (FoundOne foundOne) {
            return foundOne.region;
        }
    }

    /**
     * Returns a list of members of the Measures dimension which are mentioned
     * somewhere in a region specification.
     *
     * @param region Cell region
     * @return List of members mentioned in cell region specification
     */
    public static List<Member> findMeasures(CellRegion region) {
        final List<Member> list = new ArrayList<>();
        final CellRegionVisitor visitor =
            new CellRegionVisitorImpl() {
                @Override
				public void visit(MemberRegion region) {
                    if (region.getDimensionality().getFirst().isMeasures()) {
                        list.addAll(region.getMembers());
                    }
                }

                @Override
				public void visit(MemberRangeCellRegion region) {
                    if (region.level.getDimension().isMeasures()) {
                        // hard throw, not assert: with -da (the production
                        // default) the assert was a silent pass-through and
                        // the malformed region flushed nothing predictable
                        throw new IllegalArgumentException(
                            "ranges on the measures dimension are not supported");
                    }
                }
            };
        ((CellRegionShape) region).accept(visitor);
        return list;
    }

    public static SegmentColumn[] findAxisValues(CellRegion region) {
        final List<SegmentColumn> list =
            new ArrayList<>();
        final CellRegionVisitor visitor =
            new CellRegionVisitorImpl() {
                @Override
				public void visit(MemberRegion region) {
                    if (region.getDimensionality().getFirst().isMeasures()) {
                        return;
                    }
                    final Map<String, Set<Comparable>> levels =
                        new HashMap<>();
                    for (Member member : region.getMembers()) {
                        while (true) {
                            if (member == null || member.isAll()) {
                                break;
                            }
                            final String ccName =
                                genericSql(Star.of(member.getLevel()).keyExp());
                            if (!levels.containsKey(ccName)) {
                                levels.put(
                                    ccName, new HashSet<>());
                            }
                                levels.get(ccName).add(
                                    (Comparable) Star.keyOf(member).key());
                            member = member.getParentMember();
                        }
                    }
                    for (Entry<String, Set<Comparable>> entry
                        : levels.entrySet())
                    {
                        // Now sort and convert to an ArraySortedSet.
                        final Comparable[] keys =
                            entry.getValue().toArray(
                                new Comparable[entry.getValue().size()]);
                        if (keys.length == 1 && keys[0].equals(true)) {
                            list.add(
                                new SegmentColumn(
                                    entry.getKey(),
                                    -1,
                                    null));
                        } else {
                            Arrays.sort(
                                keys,
                                RolapUtil.SqlNullSafeComparator.instance);
                            //noinspection unchecked
                            list.add(
                                new SegmentColumn(
                                    entry.getKey(),
                                    -1,
                                    new ArraySortedSet(keys)));
                        }
                    }
                }

                @Override
				public void visit(MemberRangeCellRegion region) {
                    // We translate all ranges into wildcards.
                    // FIXME Optimize this by resolving the list of members
                    // into an actual list of values for ConstrainedColumn
                    list.add(
                        new SegmentColumn(
                            genericSql(Star.of(region.level).keyExp()),
                            -1,
                            null));
                }
            };
        ((CellRegionShape) region).accept(visitor);
        // A union region visits each part separately; merge same-column
        // entries into one (value union, wildcard wins), otherwise a
        // two-part flush on one level intersects with neither part.
        final Map<String, SegmentColumn> merged = new LinkedHashMap<>();
        for (SegmentColumn column : list) {
            merged.merge(column.columnExpression, column, (a, b) -> {
                if (a.values == null || b.values == null) {
                    return new SegmentColumn(a.columnExpression, -1, null);
                }
                final Set<Comparable> union = new HashSet<>(a.values);
                union.addAll(b.values);
                final Comparable[] keys = union.toArray(new Comparable[0]);
                Arrays.sort(keys, RolapUtil.SqlNullSafeComparator.instance);
                return new SegmentColumn(
                    a.columnExpression, -1, new ArraySortedSet(keys));
            });
        }
        return merged.values().toArray(SegmentColumn[]::new);
    }

    public static List<RolapStar> getStarList(CellRegion region) {
        // Figure out which measure (therefore star) it belongs to.
        List<RolapStar> starList = new ArrayList<>();
        final List<Member> measuresList = findMeasures(region);
        for (Member measure : measuresList) {
            // a stored measure names its star; a flush of the cells of a measure without one reaches no segment
            if (Star.isStored(measure) && Star.of(measure).starMeasure() != null) {
                final RolapStar.Measure starMeasure = Star.of(measure).starMeasure();
                if (!starList.contains(starMeasure.getStar())) {
                    starList.add(starMeasure.getStar());
                }
            }
        }
        return starList;
    }

    @Override
	public void printCacheState(
        final PrintWriter pw,
        final CellRegion region)
    {
        final List<RolapStar> starList = getStarList(region);
        for (RolapStar star : starList) {
            star.print(pw, "", false);
        }

		AbstractBasicContext abc = (AbstractBasicContext) connection.getContext();
        final OlapSegmentCacheManager manager =
                ((AggregationManager) abc
                        .getAggregationManager()).peekSegmentCacheManager(this.connection);

        // Create ExecutionImpl for printCacheState operation
        final Statement statement = connection.getInternalStatement();
        final ExecutionImpl execution = new ExecutionImpl(statement,
            ExecuteDurationUtil.executeDurationValue(connection.getContext()));

        ExecutionContext.where(execution.asContext(), () -> {
            manager.printCacheState(region, pw, ExecutionContext.current());
        });
    }

    /**
     * A set of members as a flush names them: the hierarchies whose loaders forget what they read. Members
     * are loaded per hierarchy (MemberLoader), so a set names hierarchies, as ProviderCacheControl's does.
     */
    private record Members(Set<RuntimeHierarchy> hierarchies)
            implements MemberSet {
    }

    private static Members members(MemberSet set) {
        if (set instanceof Members ours) {
            return ours;
        }
        throw new IllegalArgumentException("A set of members of this catalog is built by its cache control, not "
                + set);
    }

    @Override
	public MemberSet createMemberSet(Member member, boolean descendants) {
        return new Members(member.getHierarchy() instanceof RuntimeHierarchy h
                ? Set.of(h) : Set.of());
    }

    @Override
	public MemberSet createMemberSet(boolean lowerInclusive, Member lowerMember, boolean upperInclusive,
            Member upperMember, boolean descendants) {
        return createMemberSet(lowerMember != null ? lowerMember : upperMember, descendants);
    }

    @Override
	public MemberSet createUnionSet(MemberSet... args) {
        Set<RuntimeHierarchy> hierarchies = new LinkedHashSet<>();
        for (MemberSet set : args) {
            hierarchies.addAll(members(set).hierarchies());
        }
        return new Members(hierarchies);
    }

    /** A set names hierarchies; there is nothing a level could narrow. */
    @Override
	public MemberSet filter(Level level, MemberSet baseSet) {
        return members(baseSet);
    }

    /** The loaders of the set's hierarchies forget what they read; the next question reads the source again. */
    @Override
	public void flush(MemberSet memberSet) {
        for (RuntimeHierarchy hierarchy : members(memberSet).hierarchies()) {
            if (hierarchy.loader() != null) {
                hierarchy.loader().forget();
            }
        }
    }

    /**
     * Members change in their source, which a flush makes the catalog read again; they are not edited in the cache
     * (as ProviderCacheControl).
     */
    private static UnsupportedOperationException editing() {
        return new UnsupportedOperationException("Members change in their source, which a member flush reads again;"
                + " they are not edited in the cache");
    }

    @Override
	public MemberEditCommand createCompoundCommand(List<MemberEditCommand> commandList) {
        throw editing();
    }

    @Override
	public MemberEditCommand createCompoundCommand(MemberEditCommand... commands) {
        throw editing();
    }

    @Override
	public MemberEditCommand createDeleteCommand(Member member) {
        throw editing();
    }

    @Override
	public MemberEditCommand createDeleteCommand(MemberSet s) {
        throw editing();
    }

    @Override
	public MemberEditCommand createAddCommand(Member member) {
        throw editing();
    }

    @Override
	public MemberEditCommand createMoveCommand(Member member, Member loc) {
        throw editing();
    }

    @Override
	public MemberEditCommand createSetPropertyCommand(Member member, String name, Object value) {
        throw editing();
    }

    @Override
	public MemberEditCommand createSetPropertyCommand(MemberSet members, Map<String, Object> propertyValues) {
        throw editing();
    }

    @Override
	public void execute(MemberEditCommand cmd) {
        throw editing();
    }

    // cell cache control implementation

    /**
     * Cell region formed a range of members between a lower and upper bound.
     */
    public static class MemberRangeCellRegion implements CellRegionShape {
        // the region reads only the level's key column (Star.of(level).keyExp())
        private final Member lowerMember;
        private final boolean lowerInclusive;
        private final Member upperMember;
        private final boolean upperInclusive;
        private final boolean descendants;
        private final Level level;

        MemberRangeCellRegion(
            Member lowerMember,
            boolean lowerInclusive,
            Member upperMember,
            boolean upperInclusive,
            boolean descendants)
        {
            assert lowerMember != null || upperMember != null;
            assert lowerMember == null
                || upperMember == null
                || lowerMember.getLevel() == upperMember.getLevel();
            assert !(lowerMember == null && lowerInclusive);
            assert !(upperMember == null && upperInclusive);
            this.lowerMember = lowerMember;
            this.lowerInclusive = lowerInclusive;
            this.upperMember = upperMember;
            this.upperInclusive = upperInclusive;
            this.descendants = descendants;
            this.level =
                lowerMember == null
                ? upperMember.getLevel()
                : lowerMember.getLevel();
        }

        @Override
		public List<Dimension> getDimensionality() {
            return Collections.singletonList(level.getDimension());
        }

        public Level getLevel() {
            return level;
        }

        @Override
		public String toString() {
            final StringBuilder sb = new StringBuilder("Range(");
            if (lowerMember == null) {
                sb.append("null");
            } else {
                sb.append(lowerMember);
                if (lowerInclusive) {
                    sb.append(" inclusive");
                } else {
                    sb.append(" exclusive");
                }
            }
            sb.append(" to ");
            if (upperMember == null) {
                sb.append("null");
            } else {
                sb.append(upperMember);
                if (upperInclusive) {
                    sb.append(" inclusive");
                } else {
                    sb.append(" exclusive");
                }
            }
            sb.append(")");
            return sb.toString();
        }

        /**
         * A range says which members lie in it through the level it is on; whether one single cell lies
         * in it is a question this art answers by turning the range into a predicate, not cell by cell.
         */
        @Override
        public boolean covers(List<? extends Member> coordinate) {
            throw new UnsupportedOperationException(
                "A range of members is read as a predicate, not cell by cell");
        }

        // the question forgetting asks of the shared shapes; a range answers it through its predicate as well
        @Override
        public boolean touches(List<? extends Member> coordinate) {
            throw new UnsupportedOperationException(
                "A range of members is read as a predicate, not cell by cell");
        }

        @Override
        public void accept(CellRegionVisitor visitor) {
            visitor.visitOther(this);
        }

        public boolean getLowerInclusive() {
            return lowerInclusive;
        }

        public Member getLowerBound() {
            return lowerMember;
        }

        public boolean getUpperInclusive() {
            return upperInclusive;
        }

        public Member getUpperBound() {
            return upperMember;
        }
    }

    private static class FoundOne extends RuntimeException {
        private final transient UnionRegion region;

        public FoundOne(UnionRegion region) {
            this.region = region;
        }
    }

    /**
     * Reads a region shape by shape and does nothing with any of them; a caller overrides the shapes it
     * cares about. The range of members is this art's own shape, so it arrives through
     * {@link CellRegionVisitor#visitOther}.
     */
    private static class CellRegionVisitorImpl implements CellRegionVisitor {
        @Override
        public void visit(MemberRegion region) {
            // nothing to do
        }

        public void visit(MemberRangeCellRegion region) {
            // nothing to do
        }

        @Override
        public void visit(UnionRegion region) {
            // nothing to do
        }

        @Override
        public void visit(CrossjoinRegion region) {
            // nothing to do
        }

        @Override
        public void visit(EmptyRegion region) {
            // nothing to do
        }

        @Override
        public void visitOther(CellRegion region) {
            if (region instanceof MemberRangeCellRegion range) {
                visit(range);
            }
        }
    }



}
