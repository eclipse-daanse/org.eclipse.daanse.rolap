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
package org.eclipse.daanse.rolap.common;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.runtime.RuntimeCatalog;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.eclipse.daanse.rolap.common.agg.SegmentCacheManager;
import org.eclipse.daanse.rolap.common.agg.SegmentCacheStats;
import org.eclipse.daanse.rolap.common.catalog.RolapCatalogCache;
import org.eclipse.daanse.rolap.common.catalog.SqlCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.benmanes.caffeine.cache.stats.CacheStats;
import org.eclipse.daanse.olap.runtime.MemberBudget;

/**
 * One read-only snapshot over every cache family's existing recordStats
 * read-sides - the aggregation the per-cache javadoc has promised as
 * "feeds the planned telemetry export; nothing reads the stats yet".
 * The later OTel exporter registers gauges over exactly this record;
 * until then {@link #capture} logs the summary at debug and the testkit
 * probes can print it.
 *
 * Capture is read-only and lock-free: it walks the LIVE catalogs (the
 * pooled list), each hierarchy's member caches (raw
 * and cube-wrapper level, identity-deduped) and the segment store
 * workers. Numbers are Caffeine/ LongAdder snapshots - consistent per
 * counter, not across counters.
 */
public final class CacheStatsReport {

    private static final Logger LOGGER = LoggerFactory.getLogger(CacheStatsReport.class);

    private CacheStatsReport() {
    }

    /** The aggregate; every field is a plain snapshot, never live state. */
    public record Snapshot(
            CacheStats catalogLive,
            long catalogLoads,
            long catalogLoadNanos,
            long membersHeld,
            long memberLoadersForgotten,
            Map<String, CacheStats> nativeTupleCaches,
            List<SegmentCacheStats> segmentStores) {

        /** Human-readable multi-line summary (debug logs, probe reports). */
        public String formatted() {
            StringBuilder sb = new StringBuilder(256);
            sb.append("cache stats snapshot\n");
            sb.append("  catalogs: live=").append(brief(catalogLive))
              .append(" loads=").append(catalogLoads)
              .append(" loadMillis=").append(catalogLoadNanos / 1_000_000).append('\n');
            sb.append("  members: held=").append(membersHeld)
              .append(" loadersForgotten=").append(memberLoadersForgotten).append('\n');
            nativeTupleCaches.forEach((name, stats) ->
                sb.append("  native ").append(name).append(": ").append(brief(stats)).append('\n'));
            for (SegmentCacheStats store : segmentStores) {
                sb.append("  store ").append(store).append('\n');
            }
            return sb.toString();
        }

        private static String brief(CacheStats s) {
            return "hits=" + s.hitCount() + " misses=" + s.missCount()
                + " evictions=" + s.evictionCount();
        }
    }

    /** Captures the aggregate and logs it at debug. */
    public static Snapshot capture(RolapContext context) {
        // the cast serves ONLY the stats read-sides below (no SPI exists
        // for them); the catalog walk goes through the SPI listing
        RolapCatalogCache catalogCache = (RolapCatalogCache) context.getCatalogCache();

        long membersHeld = 0;
        long loadersForgotten = 0;
        Map<String, CacheStats> nativeStats = new LinkedHashMap<>();
        for (Object pooled : context.getCatalogCache().getCachedCatalogs()) {
            SqlCatalog catalog =
                    ((RuntimeCatalog) pooled).family();
            // key by catalog KEY, not name: content-identical catalogs
            // under different connections are distinct pools and must not
            // silently sum into one bucket
            catalog.nativeRegistry().nativeCacheStats().forEach((name, stats) ->
                nativeStats.merge(catalog.getKey() + "/" + name, stats, CacheStats::plus));
            // members live in the loaders of the bound tree; the catalog's member budget bounds them and
            // counts the hierarchies it made forget, by the limit and under memory pressure together
            MemberBudget budget =
                    ((RuntimeCatalog) pooled).memberBudget();
            if (budget != null) {
                membersHeld += budget.loaded();
                loadersForgotten += budget.forgottenByBudget() + budget.forgottenUnderPressure();
            }
        }

        List<SegmentCacheStats> stores = List.of();
        if (context instanceof AbstractBasicContext<?> basic
                && basic.getAggregationManager() != null
                && basic.getAggregationManager().getSegmentCacheManager()
                    instanceof SegmentCacheManager segmentCacheManager) {
            stores = segmentCacheManager.getCacheStats();
        }

        Snapshot snapshot = new Snapshot(
            catalogCache.getCacheStats(),
            catalogCache.catalogLoadCount(),
            catalogCache.catalogLoadNanos(),
            membersHeld,
            loadersForgotten,
            nativeStats,
            stores);
        if (LOGGER.isDebugEnabled()) {
            LOGGER.debug(snapshot.formatted());
        }
        return snapshot;
    }

}
