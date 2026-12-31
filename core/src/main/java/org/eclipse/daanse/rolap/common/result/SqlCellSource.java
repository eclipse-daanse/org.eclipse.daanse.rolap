/*
// This software is subject to the terms of the Eclipse Public License v1.0
// Agreement, available at the following URL:
// http://www.eclipse.org/legal/epl-v10.html.
// You must accept the terms of that agreement to use this software.
//
// Copyright (C) 2004-2005 Julian Hyde
// Copyright (C) 2005-2020 Hitachi Vantara and others
// All Rights Reserved.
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

package org.eclipse.daanse.rolap.common.result;

import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.olap.api.element.Cube;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.eclipse.daanse.olap.api.result.ErrorValue;
import org.eclipse.daanse.olap.api.result.ObjectValue;
import org.eclipse.daanse.rolap.common.sql.SqlQueryCapabilities;
import org.eclipse.daanse.sql.dialect.api.Dialect;
import org.eclipse.daanse.olap.api.monitor.event.CellCacheEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.eclipse.daanse.olap.api.result.NullValue;
import org.eclipse.daanse.olap.api.agg.OlapAggregationManager;
import org.eclipse.daanse.olap.api.cache.CacheCommand;
import org.eclipse.daanse.olap.api.exception.CellRequestQuantumExceededException;
import org.eclipse.daanse.olap.api.execution.Execution;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.olap.spi.SegmentBody;
import org.eclipse.daanse.olap.spi.SegmentHeader;
import org.eclipse.daanse.olap.spi.SegmentIdentity;
import  org.eclipse.daanse.olap.util.Pair;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.rolap.common.RolapAggregationManager;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.provider.api.spi.CellQuery;
import org.eclipse.daanse.olap.provider.api.spi.CellSink;
import org.eclipse.daanse.olap.provider.api.spi.CellSource;
import org.eclipse.daanse.olap.provider.api.spi.LevelRef;
import org.eclipse.daanse.olap.provider.api.spi.ProviderCapabilities;
import org.eclipse.daanse.olap.provider.api.spi.QueryContext;
import org.eclipse.daanse.olap.runtime.KnownCells;
import org.eclipse.daanse.olap.runtime.LoadsCells;
import org.eclipse.daanse.olap.runtime.RuntimeCube;
import org.eclipse.daanse.olap.runtime.RuntimeMeasure;
import org.eclipse.daanse.olap.runtime.RuntimeMember;
import org.eclipse.daanse.rolap.common.agg.AggregationManager;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.rolap.common.agg.Segment;
import org.eclipse.daanse.rolap.common.agg.SegmentBuilder;
import org.eclipse.daanse.rolap.common.agg.SegmentCacheManager;
import org.eclipse.daanse.rolap.common.agg.SegmentCacheManager.SegmentCacheIndexRegistry;
import org.eclipse.daanse.rolap.common.agg.SegmentWithData;
import org.eclipse.daanse.rolap.common.star.RolapStar;

/**
 * The cell source of the SQL family: the shared cell reader of the runtime asks it for the cells a pass could
 * not answer ({@link LoadsCells}); it turns them into cell requests, batches them, serves what the segment
 * cache already holds and loads the rest into the segment cache ({@link #managesOwnCellCache()}).
 *
 * <p>Cell requests are recorded compactly; nothing is evaluated here -- the reader re-runs the pass once the
 * cells are loaded.
 */
public class SqlCellSource implements CellSource, LoadsCells, ProviderCapabilities {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqlCellSource.class);


    private final int cellRequestLimit;

    private final Cube cube;




    private final AggregationManager aggMgr;

    private final boolean cacheEnabled;

    /**
     * Publishes a rollup like the SQL load does: register the header in the
     * index FIRST (synchronously, on the actor) so a flush sees the segment
     * and its remove is sequenced behind the put; then release the slot and
     * write to the caches via cacheLoaded. Two actor round-trips on purpose:
     * the registration must be visible before the shared publication path
     * runs, and merging both would duplicate cacheLoaded's internals.
     * cacheLoaded is the slot's ONLY completer, so a throw between the two
     * calls must fail the slot - an open slot serves an eternally pending
     * future to every later reader of the id.
     */
    static void publishRollup(SegmentCacheManager cacheMgr,
            SegmentWithData segmentWithData, SegmentHeader header, SegmentBody body) {
        final ExecutionContext executionContext = ExecutionContext.current();
        try {
            // the add itself is INSIDE the bracket: an interrupt of this
            // thread while parked on the actor round-trip leaves the add
            // running to completion on the actor - the slot is then open
            // with nobody to complete it
            cacheMgr.execute(
                new CacheCommand<Void>() {
                    @Override
                    public Void call() throws Exception {
                        ((SegmentCacheIndexRegistry) cacheMgr.getIndexRegistry())
                            .getIndex(segmentWithData.getStar())
                            .add(segmentWithData.getHeader(), true);
                        return null;
                    }
                    @Override
                    public ExecutionContext getExecutionContext() {
                        return executionContext;
                    }
                });
            cacheMgr.cacheLoaded(segmentWithData.getStar(), header, body,
                CellCacheEvent.Source.ROLLUP);
        } catch (RuntimeException | Error e) {
            // fail the slot SYNCHRONOUSLY (execute, not a fire-and-forget
            // event: the dominant trigger is a rejected event, and a
            // second event would be rejected identically). The interrupt
            // flag is parked around the recovery - an interrupted thread
            // could not run the round-trip that closes the slot.
            final boolean wasInterrupted = Thread.interrupted();
            try {
                cacheMgr.execute(
                    new CacheCommand<Void>() {
                        @Override
                        public Void call() throws Exception {
                            ((SegmentCacheIndexRegistry) cacheMgr.getIndexRegistry())
                                .getIndex(segmentWithData.getStar())
                                .loadFailed(segmentWithData.getHeader(), e);
                            return null;
                        }
                        @Override
                        public ExecutionContext getExecutionContext() {
                            return executionContext;
                        }
                    });
            } catch (RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            } finally {
                if (wasInterrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            throw e;
        }
    }

    private final SegmentCacheManager cacheMgr;



    private final List<CellRequest> cellRequests = new ArrayList<>();

    /**
     * Segment identities this reader has already peeked. A peek is one
     * synchronous actor round-trip; cells of the same identity share the
     * result — a converted segment sits in the working store, and a
     * negative answer is not asked again.
     */
    private final Set<SegmentIdentity> peekedIdentities = new HashSet<>();

    /** Whether this execution has asked for a cell nobody knew; until then a cell's segment is peeked. */
    private boolean missedOnce;

    /** The request of every cell this execution read, by measure, coordinate and member lists. */
    private final Map<List<Object>, CellRequest> requests = new HashMap<>();

    private final Execution execution;

    /**
     * The cell source of one execution over a cube.
     *
     * @param execution the execution the calling statement belongs to, checked for cancel
     * @param cube      the cube the requests belong to
     * @param aggMgr    the aggregation manager
     */
    public SqlCellSource(
        Execution execution,
        Cube cube,
        OlapAggregationManager aggMgr)
    {
        this.execution = execution;
        if (cube == null || execution == null) {
            throw new IllegalArgumentException("SqlCellSource: cube and execution should not be null");
        }
        this.cube = cube;
        this.aggMgr = (AggregationManager)aggMgr;
        cacheMgr = (SegmentCacheManager)aggMgr.getSegmentCacheManager(execution.getDaanseStatement().getDaanseConnection());
        cacheEnabled = !cube.getCatalog().getInternalConnection().getContext().getConfig().disableCaching();
        Integer cellBatchSize = cube.getCatalog().getInternalConnection().getContext()
                .getConfig().cellBatchSize();
        cellRequestLimit =
            cellBatchSize <= 0
                ? 100000 // TODO Make this logic into a pluggable algorithm.
                : cellBatchSize;
    }

    /**
     * The cell as the working store and the segment cache know it now. Its request is formed as
     * {@link RolapAggregationManager#makeRequest(Member[], List, java.util.function.Predicate)} forms it; a
     * cell no aggregation can hold is known to be empty. As long as this execution has asked for nothing it
     * did not know, a segment the cache manager holds for the cell's identity is peeked synchronously: a warm
     * query then takes one pass.
     */
    @Override
    public Object known(RuntimeCube queryCube, RuntimeMeasure measure, List<RuntimeMember> coordinate,
            List<List<List<RuntimeMember>>> lists) {
        final CellRequest request = requestFor(measure, coordinate, lists);
        if (request == null || request.isUnsatisfiable()) {
            return KnownCells.EMPTY;
        }
        Object o = aggMgr.getCellFromCache(request);
        if (o == null
            && cacheEnabled
            && !missedOnce
            && peekedIdentities.add(request.segmentIdentity()))
        {
            SegmentWithData segmentWithData = cacheMgr.peek(request);
            if (segmentWithData != null) {
                segmentWithData.getStar().register(segmentWithData);
                o = aggMgr.getCellFromCache(request);
            }
        }
        if (o == null) {
            missedOnce = true;
            return null;
        }
        return switch (RolapAggregationManager.toCellValue(o, NullValue.INSTANCE)) {
            case NullValue n -> KnownCells.EMPTY;
            case ObjectValue v -> v.value();
            case ErrorValue err -> err.cause();
            default -> o;
        };
    }

    /** Loads the cells asked for: their requests, batched, rolled up and read as {@link #loadAggregations()} does. */
    @Override
    public void load(List<CellAsk> asks, QueryContext context) {
        for (CellAsk ask : asks) {
            CellRequest request = requestFor(ask.measure(), ask.coordinate(), ask.lists());
            if (request != null && !request.isUnsatisfiable()) {
                cellRequests.add(request);
            }
        }
        loadAggregations();
    }

    /** This source loads by itself ({@link #load}); it forms no answer to a cell query. */
    @Override
    public void fetch(CellQuery query, QueryContext context, CellSink sink) {
        throw new UnsupportedOperationException("SqlCellSource loads the cells a pass booked through load(..)");
    }

    /** Keeps its own cache: the segments. */
    @Override
    public boolean managesOwnCellCache() {
        return true;
    }

    /**
     * Never from the children in the reader: the segment cache rolls up by itself, and a rollup in the reader
     * would change the SQL a query sends.
     */
    @Override
    public boolean rollupSafe(LevelRef level) {
        return false;
    }

    /** The request of one cell, made once per execution. */
    private CellRequest requestFor(RuntimeMeasure measure, List<RuntimeMember> coordinate,
            List<List<List<RuntimeMember>>> lists) {
        List<Object> key = new ArrayList<>(3);
        key.add(measure);
        key.add(coordinate);
        key.add(lists);
        if (requests.containsKey(key)) {
            return requests.get(key);
        }
        List<Member> members = new ArrayList<>(coordinate.size() + 1);
        members.add(measure);
        for (RuntimeMember member : coordinate) {
            if (!member.isAll()) {
                members.add(member);
            }
        }
        @SuppressWarnings({ "unchecked", "rawtypes" })
        List<List<List<Member>>> asMembers = (List) lists;
        CellRequest request = RolapAggregationManager.makeRequest(members.toArray(new Member[0]), asMembers,
            unrelated -> unrelatedStays(measure, unrelated));
        requests.put(key, request);
        return request;
    }

    /**
     * Whether a member of a dimension the measure's cube does not reach is left standing (the cell is then read at
     * the dimension's top) instead of making the cell empty: what the evaluator answered through
     * mightReturnNullForUnrelatedDimension and needToReturnNullForUnrelatedDimension -- the context switch
     * ignoreMeasureForNonJoiningDimension, a cube that draws from other cubes, and either the usage keeping
     * unrelated dimensions or the measure reaching the member's dimension after all.
     */
    private boolean unrelatedStays(RuntimeMeasure measure, Member member) {
        if (!cube.getCatalog().getInternalConnection().getContext().getConfig()
            .ignoreMeasureForNonJoiningDimension() || !cube.hasMeasuresOfPartialReach()) {
            return false;
        }
        return cube.unrelatedDimensionsStayFor(measure)
            || measure.dimensionsNotReached(new Member[] {member}).isEmpty();
    }

    public final void recordCellRequest(CellRequest request) {
        if (request.isUnsatisfiable()) {
            throw new IllegalArgumentException("request.isUnsatisfiable is true");
        }
        cellRequests.add(request);
        if (cellRequests.size() % cellRequestLimit == 0) {
            // Signal that it's time to ask the cache manager if it has cells
            // we need in the cache. Not really an exception.
            throw CellRequestQuantumExceededException.INSTANCE;
        }
    }

    /**
     * Resolves any pending cell reads using the cache. After calling this
     * method, all cells requested in a given batch are loaded into this
     * statement's local cache.
     *
     * The method is implemented by making an asynchronous call to the cache
     * manager. The result is a list of segments that satisfies every cell
     * request.
     *
     * The client should put the resulting segments into its "query local"
     * cache, to ensure that future cells in that segment can be answered
     * without a call to the cache manager. (That is probably 1000x faster.)
     *
     * The cache manager does not inform where client where each segment
     * came from. There are several possibilities:
     *
     *
     *     Segment was already in cache (header and body)
     *     Segment is in the process of being loaded by executing a SQL
     *     statement (probably due to a request from another client)
     *     Segment is in an external cache (that is, header is in the cache,
     *        body is not yet)
     *     Segment can be created by rolling up one or more cache segments.
     *        (And of course each of these segments might be "paged out".)
     *     By executing a SQL {@code GROUP BY} statement
     *
     *
     * Furthermore, segments in external cache may take some time to retrieve
     * (a LAN round trip, say 1 millisecond, is a reasonable guess); and the
     * request may fail. (It depends on the cache, but caches are at liberty
     * to 'forget' segments.) So, any strategy that relies on cache segments
     * should be able to fall back. Even if there are fall backs, only one call
     * needs to be made to the cache manager.
     *
     * @return Whether any aggregations were loaded.
 */
    public boolean loadAggregations() {
        if (cellRequests.isEmpty()) {
            return false;
        }

        // List of futures yielding segments populated by SQL statements. If
        // loading requires several iterations, we just append to the list. We
        // don't mind if it takes a while for SQL statements to return.
        final List<Future<Map<Segment, SegmentWithData>>> sqlSegmentMapFutures =
            new ArrayList<>();

        final List<CellRequest> cellRequests1 =
            new ArrayList<>(cellRequests);

        preloadColumnCardinality(cellRequests1);

        for (int iteration = 0;; ++iteration) {
            final BatchLoader.LoadBatchResponse response =
                cacheMgr.execute(
                    new BatchLoader.LoadBatchCommand(
                        ExecutionContext.current(),
                        cacheMgr,
                        SqlQueryCapabilities.of(getDialect()),
                        cube,
                        Collections.unmodifiableList(cellRequests1)));

            int failureCount = 0;

            // Segments that have been retrieved from cache this cycle. Allows
            // us to reduce calls to the external cache.
            Map<SegmentHeader, SegmentBody> headerBodies =
                new HashMap<>();

            // Load each suggested segment from cache, and place it in
            // thread-local cache. Note that this step can't be done by the
            // cacheMgr -- it's our cache.
            for (SegmentHeader header : response.cacheSegments) {
                final SegmentBody body = storedBody(header);
                if (body == null) {
                    // REVIEW: This is an async call. It will return before the
                    // index is informed that this header is there,
                    // so a LoadBatchCommand might still return
                    // it on the next iteration.
                    if (Star.of(cube).star() != null) {
                        cacheMgr.remove(Star.of(cube).star(), header);
                    }
                    ++failureCount;
                    continue;
                }
                headerBodies.put(header, body);
                final SegmentWithData segmentWithData;
                try {
                    segmentWithData = response.convert(header, body);
                } catch (IllegalArgumentException e) {
                    // a store-read header whose key carries bits this star
                    // does not know cannot be converted; treat it like a
                    // missing body - drop it from the index and reload -
                    // instead of aborting the query on every locate
                    LOGGER.warn("dropping unconvertible store segment {}", header.getUniqueID(), e);
                    headerBodies.remove(header);
                    if (Star.of(cube).star() != null) {
                        cacheMgr.remove(Star.of(cube).star(), header);
                    }
                    ++failureCount;
                    continue;
                }
                segmentWithData.getStar().register(segmentWithData);
            }

            // Perform each suggested rollup.
            //
            // TODO this could be improved.
            // See http://jira.pentaho.com/browse/MONDRIAN-1195

            for (final BatchLoader.RollupInfo rollup : response.rollups) {
                // Gather the required segments.
                Map<SegmentHeader, SegmentBody> map =
                    findResidentRollupCandidate(headerBodies, rollup);
                if (map == null) {
                    // None of the candidate segment-sets for this rollup was
                    // all present in the cache.
                    continue;
                }

                final Set<String> keepColumns = new HashSet<>();
                for (RolapStar.Column column : rollup.constrainedColumns) {
                    keepColumns.add(column.genericSql());
                }
                Pair<SegmentHeader, SegmentBody> rollupHeaderBody;
                try {
                    rollupHeaderBody = SegmentBuilder.rollup(
                        map,
                        keepColumns,
                        rollup.constrainedColumnsBitKey,
                        rollup.measure.getAggregator().getRollup(),
                        rollup.measure.getDatatype(),
                        cacheMgr.getContext().getConfig().sparseSegmentCountThreshold(),
                        cacheMgr.getContext().getConfig().sparseSegmentDensityThreshold());
                } catch (IllegalStateException e) {
                    // the builder's corruption guard (an inexpressible
                    // excluded region): skip THIS rollup. failureCount is
                    // bumped like the unconvertible-header path - without
                    // it the loop broke with the cells unloaded and no SQL
                    // issued, and the query span to its eval-depth limit;
                    // with it the iteration cap ends the query with the
                    // real cause in the log
                    LOGGER.warn("skipping rollup of {}: {}",
                        rollup.constrainedColumnsBitKey, e.getMessage());
                    failureCount++;
                    continue;
                }

                final SegmentHeader header = rollupHeaderBody.left;
                final SegmentBody body = rollupHeaderBody.right;

                if (headerBodies.containsKey(header)) {
                    // We had already created this segment, somehow.
                    continue;
                }

                headerBodies.put(header, body);

                final SegmentWithData segmentWithData =
                    response.convert(header, body);

                // Register this segment with the local star.
                segmentWithData.getStar().register(segmentWithData);

                // Publish like the SQL load does: register the header in the
                // index FIRST (synchronously, on the actor) so a flush sees
                // the segment and its remove is sequenced behind the put;
                // then release the slot and write to the caches. Other
                // instances hit the shared rollup instead of recomputing it.
                // A flush that ran before this registration can still be
                // overwritten by a rollup computed from pre-flush data —
                // accepted, same as in the loader.
                if (cacheMgr.isSegmentCachingEnabled(segmentWithData.getStar(), header.cubeName)) {
                    publishRollup(cacheMgr, segmentWithData, header, body);
                }
            }

            // Wait for SQL statements to end -- but only if there are no
            // failures.
            //
            // If there are failures, and its the first iteration, it's more
            // urgent that we create and execute a follow-up request. We will
            // wait for the pending SQL statements at the end of that.
            //
            // If there are failures on later iterations, wait for SQL
            // statements to end. The cache might be porous. SQL might be the
            // only way to make progress.
            sqlSegmentMapFutures.addAll(response.sqlSegmentMapFutures);
            if (failureCount == 0 || iteration > 0) {
                // Wait on segments being loaded by someone else.
                for (Map.Entry<SegmentHeader, Future<SegmentBody>> entry
                    : response.futures.entrySet())
                {
                    final SegmentHeader header = entry.getKey();
                    final Future<SegmentBody> bodyFuture = entry.getValue();
                    final SegmentBody body = awaitSegmentFuture(
                        bodyFuture,
                        "Waiting for someone else's segment to load via SQL");
                    final SegmentWithData segmentWithData =
                        response.convert(header, body);
                    segmentWithData.getStar().register(segmentWithData);
                }

                // Wait on segments being loaded by SQL statements we asked for.
                for (Future<Map<Segment, SegmentWithData>> sqlSegmentMapFuture
                    : sqlSegmentMapFutures)
                {
                    final Map<Segment, SegmentWithData> segmentMap =
                        awaitSegmentFuture(
                            sqlSegmentMapFuture,
                            "Waiting for segment to load via SQL");
                    for (SegmentWithData segmentWithData : segmentMap.values())
                    {
                        segmentWithData.getStar().register(segmentWithData);
                    }
                    // TODO: also pass back SegmentHeader and SegmentBody,
                    // and add these to headerBodies. Might help?
                }
            }

            if (failureCount == 0) {
                break;
            }

            // Figure out which cell requests are not satisfied by any of the
            // segments retrieved.
            List<CellRequest> old = new ArrayList<>(cellRequests1);
            cellRequests1.clear();
            for (CellRequest cellRequest : old) {
                if (cellRequest.getMeasure().getStar()
                    .getCellFromCache(cellRequest) == null)
                {
                    cellRequests1.add(cellRequest);
                }
            }

            if (cellRequests1.isEmpty()) {
                break;
            }

            if (cellRequests1.size() >= old.size()
                && iteration > 10)
            {
                throw Util.newError(
                    new StringBuilder("Cache round-trip did not resolve any cell requests. ")
                        .append("Iteration #").append(iteration)
                        .append("; request count ").append(cellRequests1.size())
                        .append("; requested headers: ").append(response.cacheSegments.size())
                        .append("; requested rollups: ").append(response.rollups.size())
                        .append("; requested SQL: ")
                        .append(response.sqlSegmentMapFutures.size()).toString());
            }

            // Continue loop; form and execute a new request with the smaller
            // set of cell requests.
        }

        cellRequests.clear();
        return true;
    }

    /**
     * Calls getCardinality on every constrained column BEFORE the batch
     * reaches the actor: the probe path acquires the query-limit semaphore
     * that actor-dependent SQL threads hold - firing it on the actor is one
     * half of a real deadlock cycle. The dedup is scoped PER STAR: BitKeys
     * carry positions, not stars, and a star-blind set skipped the second
     * star of a multi-star batch (virtual cubes), sending its columns to
     * the actor cold.
     */
    static void preloadColumnCardinality(List<CellRequest> cellRequests) {
        Map<RolapStar, Set<BitKey>> loaded = new HashMap<>();
        for (CellRequest req : cellRequests) {
            Set<BitKey> perStar = loaded.computeIfAbsent(
                req.getMeasure().getStar(), star -> new HashSet<>());
            if (perStar.add(req.getConstrainedColumnsBitKey())) {
                for (RolapStar.Column col : req.getConstrainedColumns()) {
                    col.getCardinality();
                }
            }
        }
    }

    /**
     * Finds a segment-list among a list of candidate segment-lists
     * for which the bodies of all segments are in cache. Returns a map
     * from segment-to-body if found, or null if not found.
     *
     * @param headerBodies Cache of bodies previously retrieved from external
     *                     cache
     *
     * @param rollup       Specifies what segments to roll up, and the
     *                     target dimensionality
     *
     * @return Collection of segment headers and bodies suitable for rollup,
     * or null
 */
    private Map<SegmentHeader, SegmentBody> findResidentRollupCandidate(
        Map<SegmentHeader, SegmentBody> headerBodies,
        BatchLoader.RollupInfo rollup)
    {
        candidateLoop:
        for (List<SegmentHeader> headers : rollup.candidateLists) {
            final Map<SegmentHeader, SegmentBody> map =
                new HashMap<>();
            for (SegmentHeader header : headers) {
                SegmentBody body = loadSegmentFromCache(headerBodies, header);
                if (body == null) {
                    // To proceed with a candidate, require all headers to
                    // be in cache.
                    continue candidateLoop;
                }
                map.put(header, body);
            }
            return map;
        }
        return null;
    }

    private SegmentBody loadSegmentFromCache(
        Map<SegmentHeader, SegmentBody> headerBodies,
        SegmentHeader header)
    {
        SegmentBody body = headerBodies.get(header);
        if (body != null) {
            return body;
        }
        body = storedBody(header);
        if (body == null) {
            if (Star.of(cube).star() != null) {
                cacheMgr.remove(Star.of(cube).star(), header);
            }
            return null;
        }
        headerBodies.put(header, body);
        return body;
    }

    /**
     * The body the stores hold for {@code header}. A loaded segment's header is in the index before its body is in the
     * stores: the load publishes the header, which releases the queries waiting for it, and queues the put of the body
     * (SegmentCacheManager.SegmentLoadSucceededEvent). A request right after it -- a rollup of the segment just loaded
     * -- that misses the body waits for the store operations on the segment still in flight and asks again; only a body
     * missing then is gone (the collector took it, or a flush removed it), and the caller forgets its header.
     */
    private SegmentBody storedBody(SegmentHeader header) {
        final SegmentBody body = cacheMgr.compositeCache.get(header);
        if (body != null) {
            return body;
        }
        final Future<?> inFlight = cacheMgr.storeOpsInFlight(header);
        if (inFlight == null) {
            return null;
        }
        awaitSegmentFuture(inFlight, "Waiting for a segment's body to reach the store");
        return cacheMgr.compositeCache.get(header);
    }

    /**
     * Waits for a segment future in one-second slices with a cancel check
     * between them: a canceled or timed-out execution stops waiting on a
     * load (possibly someone else's, which continues for its remaining
     * clients) instead of pinning its worker thread for the load's full
     * duration. Unwrap semantics mirror Util.safeGet.
     */
    private <T> T awaitSegmentFuture(Future<T> future, String message) {
        while (true) {
            execution.checkCancelOrTimeout();
            try {
                return future.get(1, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                // slice elapsed - re-check cancellation and keep waiting
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw Util.newError(e, message);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw Util.newError(cause, message);
            }
        }
    }

    /** Returns the SQL dialect. Overridden in some unit tests. */
    public Dialect getDialect() {

        final RolapStar star = Star.of(cube).star();
        if (star != null) {
            return star.getDialect();
        } else {
            return RelationalContext.of(execution.getDaanseStatement().getDaanseConnection().getContext()).getDialect();
        }
    }


}

