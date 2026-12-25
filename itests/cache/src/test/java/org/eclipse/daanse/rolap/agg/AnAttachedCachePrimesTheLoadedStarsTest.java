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
package org.eclipse.daanse.rolap.agg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.cache.CacheControl;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.spi.SegmentBody;
import org.eclipse.daanse.olap.spi.SegmentCache;
import org.eclipse.daanse.olap.spi.SegmentCache.SegmentCacheListener;
import org.eclipse.daanse.olap.spi.SegmentHeader;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.agg.SegmentCacheManager;
import org.eclipse.daanse.rolap.common.connection.InternalRolapConnection;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;
import java.util.concurrent.CopyOnWriteArrayList;
import java.time.Duration;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;

/**
 * Attaching an external segment cache primes the stars already loaded: the attach lists the store's star
 * inventory off the bind thread, takes the headers of each loaded star whose key the store knows, and registers them in
 * the local index -- so the next query reads its segment from the store instead of loading it again. Without OSGi: the
 * test attaches and detaches the store on the cache manager as the context's whiteboard binding does.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnAttachedCachePrimesTheLoadedStarsTest {

    private static final String QUERY =
        "select {[Measures].[Unit Sales]} on 0, [Gender].[Gender].Children on 1 from [Sales]";

    /** A store in memory that counts what the engine asks of it. */
    static final class CountingStore implements SegmentCache {
        final Map<SegmentHeader, SegmentBody> entries = new ConcurrentHashMap<>();
        final AtomicInteger gets = new AtomicInteger();
        final AtomicInteger puts = new AtomicInteger();
        final List<SegmentCacheListener> listeners = new CopyOnWriteArrayList<>();
        /** Off: the store names no stars at attach, so nothing is primed and only its events tell the engine. */
        volatile boolean inventory = true;

        @Override
        public Set<StarKey> knownStars() {
            return inventory ? SegmentCache.super.knownStars() : Set.of();
        }

        /** What a store does when another node wrote or removed a segment: tell its listeners, not as local. */
        void announce(SegmentCacheListener.SegmentCacheEvent.EventType type, SegmentHeader header) {
            SegmentCacheListener.SegmentCacheEvent event = new SegmentCacheListener.SegmentCacheEvent() {
                @Override
                public EventType getEventType() {
                    return type;
                }

                @Override
                public SegmentHeader getSource() {
                    return header;
                }

                @Override
                public boolean isLocal() {
                    return false;
                }
            };
            listeners.forEach(l -> l.handle(event));
        }

        @Override
        public SegmentBody get(SegmentHeader header) {
            gets.incrementAndGet();
            return entries.get(header);
        }

        @Override
        public List<SegmentHeader> getSegmentHeaders() {
            return List.copyOf(entries.keySet());
        }

        @Override
        public boolean put(SegmentHeader header, SegmentBody body) {
            puts.incrementAndGet();
            entries.put(header, body);
            return true;
        }

        @Override
        public boolean remove(SegmentHeader header) {
            return entries.remove(header) != null;
        }

        @Override
        public void tearDown() {
            entries.clear();
        }

        @Override
        public void addListener(SegmentCacheListener listener) {
            listeners.add(listener);
        }

        @Override
        public void removeListener(SegmentCacheListener listener) {
            listeners.remove(listener);
        }
    }

    @Test
    void theNextQueryReadsItsSegmentFromThePrimedStore(Context<?> context) throws Exception {
        Connection connection = context.getConnectionWithDefaultRole();
        CacheControl cacheControl = connection.getCacheControl(null);
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        SegmentCacheManager manager = (SegmentCacheManager) ((AbstractBasicContext<?>) context)
            .getAggregationManager().getSegmentCacheManager();
        CountingStore store = new CountingStore();
        cacheControl.flush(cacheControl.createMeasuresRegion(sales));

        manager.addExternalCache(store);
        try {
            Result first = executeQuery(connection, QUERY);
            await(() -> !store.entries.isEmpty(), "the query's segment reaches the store");

            // the store keeps its segments while detached; the local index forgets them
            manager.removeExternalCache(store);
            cacheControl.flush(cacheControl.createMeasuresRegion(sales));
            assertThat(cacheState(cacheControl, sales)).doesNotContain("Unit Sales");
            int putsBefore = store.puts.get();
            store.gets.set(0);

            manager.addExternalCache(store);
            await(() -> cacheState(cacheControl, sales).contains("Unit Sales"),
                "the attach primes the index with the store's headers before any query");

            Result second = executeQuery(connection, QUERY);
            assertThat(store.gets.get()).as("segment read from the store").isPositive();
            assertThat(store.puts.get()).as("no new segment loaded and stored").isEqualTo(putsBefore);
            for (int row = 0; row < 2; row++) {
                assertThat(second.getCell(new int[] {0, row}).getValue())
                    .isEqualTo(first.getCell(new int[] {0, row}).getValue());
            }
        } finally {
            manager.removeExternalCache(store);
        }
    }

    /**
     * A segment another node wrote reaches this engine through the store's event, not through priming (the store names
     * no stars at attach): ENTRY_CREATED registers the header, the query reads the segment from the store; ENTRY_DELETED
     * removes it again (SegmentCacheManager.AsyncCacheListener, externalSegmentCreated/Deleted, getStar).
     */
    @Test
    void theStoresEventsAddAndRemoveASegmentWrittenElsewhere(Context<?> context) throws Exception {
        Connection connection = context.getConnectionWithDefaultRole();
        CacheControl cacheControl = connection.getCacheControl(null);
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        SegmentCacheManager manager = (SegmentCacheManager) ((AbstractBasicContext<?>) context)
            .getAggregationManager().getSegmentCacheManager();
        CountingStore store = new CountingStore();
        cacheControl.flush(cacheControl.createMeasuresRegion(sales));

        manager.addExternalCache(store);
        try {
            executeQuery(connection, QUERY);
            await(() -> !store.entries.isEmpty(), "the query's segment reaches the store");
            SegmentHeader written = store.entries.keySet().iterator().next();

            // as if another node wrote it: this engine forgets it, the store keeps it and names no stars at attach
            manager.removeExternalCache(store);
            cacheControl.flush(cacheControl.createMeasuresRegion(sales));
            store.inventory = false;
            manager.addExternalCache(store);
            Thread.sleep(200);
            assertThat(cacheState(cacheControl, sales)).as("nothing primed").doesNotContain("Unit Sales");

            store.announce(SegmentCacheListener.SegmentCacheEvent.EventType.ENTRY_CREATED, written);
            await(() -> cacheState(cacheControl, sales).contains("Unit Sales"), "the event registers the segment");
            int putsBefore = store.puts.get();
            store.gets.set(0);
            executeQuery(connection, QUERY);
            assertThat(store.gets.get()).as("segment read from the store").isPositive();
            assertThat(store.puts.get()).as("no new segment loaded and stored").isEqualTo(putsBefore);

            store.announce(SegmentCacheListener.SegmentCacheEvent.EventType.ENTRY_DELETED, written);
            await(() -> !cacheState(cacheControl, sales).contains("Unit Sales"), "the event removes the segment");
        } finally {
            manager.removeExternalCache(store);
        }
    }

    /**
     * A store attached while the star is not loaded leaves a marker; the star primes from the store when the catalog
     * builds it again (RolapStarRegistry.getOrCreateStar, schedulePrimingIfPending, the per-star header listing). The
     * attach listing runs beside the catalog's build: a star registered before the listing set its markers is found by
     * the listing among the stars the manager has built -- it looked through the pooled catalogs and missed a catalog
     * still being built; the wait is a bound, not a clock.
     */
    @Test
    void aStarBuiltAfterTheAttachPrimesFromTheStore(Context<?> context) throws Exception {
        Connection connection = context.getConnectionWithDefaultRole();
        CacheControl cacheControl = connection.getCacheControl(null);
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        SegmentCacheManager manager = (SegmentCacheManager) ((AbstractBasicContext<?>) context)
            .getAggregationManager().getSegmentCacheManager();
        CountingStore store = new CountingStore();
        cacheControl.flush(cacheControl.createMeasuresRegion(sales));

        manager.addExternalCache(store);
        try {
            Result first = executeQuery(connection, QUERY);
            await(() -> !store.entries.isEmpty(), "the query's segment reaches the store");

            // the catalog and its stars go; attached now, the store can only leave markers
            manager.removeExternalCache(store);
            cacheControl.flushSchemaCache();
            manager.addExternalCache(store);
            int putsBefore = store.puts.get();
            store.gets.set(0);

            // the next connection builds the catalog and its star again, which primes from the store
            Connection again = context.getConnectionWithDefaultRole();
            CacheControl againControl = again.getCacheControl(null);
            Cube salesAgain = again.getCatalog().lookupCube("Sales").orElseThrow();
            await(() -> cacheState(againControl, salesAgain).contains("Unit Sales"),
                "the rebuilt star is primed from the store");
            Result second = executeQuery(again, QUERY);
            assertThat(store.gets.get()).as("segment read from the store").isPositive();
            assertThat(store.puts.get()).as("no new segment loaded and stored").isEqualTo(putsBefore);
            for (int row = 0; row < 2; row++) {
                assertThat(second.getCell(new int[] {0, row}).getValue())
                    .isEqualTo(first.getCell(new int[] {0, row}).getValue());
            }
        } finally {
            manager.removeExternalCache(store);
        }
    }

    /**
     * A catalog built past the pool, before the store comes: its star had no marker to find when it was built, and the
     * attach listing looked through the pooled catalogs only -- the star stayed cold, the query loaded from the database
     * again. The manager knows the stars it has built.
     */
    @Test
    void aStoreAttachedAfterACatalogBuiltPastThePoolPrimesItsStar(Context<?> context) throws Exception {
        Connection connection = context.getConnectionWithDefaultRole();
        CacheControl cacheControl = connection.getCacheControl(null);
        Cube sales = connection.getCatalog().lookupCube("Sales").orElseThrow();
        SegmentCacheManager manager = (SegmentCacheManager) ((AbstractBasicContext<?>) context)
            .getAggregationManager().getSegmentCacheManager();
        CountingStore store = new CountingStore();
        cacheControl.flush(cacheControl.createMeasuresRegion(sales));

        manager.addExternalCache(store);
        try {
            Result first = executeQuery(connection, QUERY);
            await(() -> !store.entries.isEmpty(), "the query's segment reaches the store");
            manager.removeExternalCache(store);
            cacheControl.flushSchemaCache();

            // the default role's connection as getConnectionWithDefaultRole opens it, only past the pool
            Connection pastThePool = new InternalRolapConnection((RolapContext) context, null, new ConnectionProps(
                List.of(), false, Locale.getDefault(), Duration.ofSeconds(-1),
                Optional.empty(), Optional.empty(), Optional.empty()));
            CacheControl pastControl = pastThePool.getCacheControl(null);
            Cube salesPast = pastThePool.getCatalog().lookupCube("Sales").orElseThrow();
            assertThat(cacheState(pastControl, salesPast)).as("built before the store came").doesNotContain("Unit Sales");

            manager.addExternalCache(store);
            int putsBefore = store.puts.get();
            store.gets.set(0);
            await(() -> cacheState(pastControl, salesPast).contains("Unit Sales"),
                "the star of the catalog built past the pool is primed from the store");
            Result second = executeQuery(pastThePool, QUERY);
            assertThat(store.gets.get()).as("segment read from the store").isPositive();
            assertThat(store.puts.get()).as("no new segment loaded and stored").isEqualTo(putsBefore);
            for (int row = 0; row < 2; row++) {
                assertThat(second.getCell(new int[] {0, row}).getValue())
                    .isEqualTo(first.getCell(new int[] {0, row}).getValue());
            }
        } finally {
            manager.removeExternalCache(store);
        }
    }

    private static String cacheState(CacheControl cacheControl, Cube cube) {
        StringWriter out = new StringWriter();
        try (PrintWriter pw = new PrintWriter(out)) {
            cacheControl.printCacheState(pw, cacheControl.createMeasuresRegion(cube));
        }
        return out.toString();
    }

    private static void await(BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("not within 10 s: " + what);
            }
            Thread.sleep(20);
        }
    }
}
