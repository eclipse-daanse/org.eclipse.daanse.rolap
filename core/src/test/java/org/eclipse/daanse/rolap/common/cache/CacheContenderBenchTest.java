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
package org.eclipse.daanse.rolap.common.cache;

import org.eclipse.daanse.olap.cache.BoundedCache;

import org.eclipse.daanse.olap.cache.SimpleCache;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.ToLongFunction;
import com.sun.management.OperatingSystemMXBean;
import org.junit.jupiter.api.Test;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * Contender benchmark for the bounded cache ({@link BoundedCache}, used by the native set cache and the runtime cell
 * cache): hit rate and CPU time under a Zipf and a scan mix, against the own reference construction, measured over
 * rotated series with CPU-time metrics (wall time drifts under foreign load).
 *
 * <p>
 * Modes via {@code -Ddaanse.cachebench.mode}: {@code smoke} (default, runs in mvn test, small and gate-free on
 * numbers) and {@code full} (long run). The soft-valued member-key contenders this benchmark compared
 * once are gone.
 */
class CacheContenderBenchTest {
    private static final boolean FULL = "full".equals(System.getProperty("daanse.cachebench.mode", "smoke"));
    private static final int ROUNDS = FULL ? 15 : 3;
    private static final int WARMUP_ROUNDS = 2;
    private static final int[] THREAD_COUNTS = FULL ? new int[] {1, 4, 8} : new int[] {1};
    private static final int OPS_PER_THREAD = FULL ? 400_000 : 50_000;


    private static final AtomicLong BLACKHOLE = new AtomicLong();

    private static long processCpuNs() {
        var os = ManagementFactory.getOperatingSystemMXBean();
        if (os instanceof OperatingSystemMXBean sun) {
            return sun.getProcessCpuTime();
        }
        return 0;
    }

    private static long totalGcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime)
                .sum();
    }

    // ------------------------------------------------------------------
    // H1/H2 — bounded contenders: hit rate + CPU under Zipf and scan mix
    // ------------------------------------------------------------------

    private static final long BOUNDED_CAP = FULL ? 10_000 : 1_000;
    private static final int BOUNDED_KEYSPACE = FULL ? 100_000 : 10_000;

    enum BoundedVariant {
        CAFFEINE_BOUNDED, OWN_BOUNDED
    }

    private static SimpleCache<Integer, int[]> createBounded(BoundedVariant variant) {
        return switch (variant) {
        case CAFFEINE_BOUNDED -> BoundedCache.weighted(BOUNDED_CAP, (k, v) -> v.length);
        case OWN_BOUNDED -> OwnBoundedCache.weighted(BOUNDED_CAP, (k, v) -> v.length);
        };
    }

    /** stable per-key weight 1..64 */
    private static int keyWeight(int index) {
        long z = index + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return 1 + (int) ((z ^ (z >>> 31)) & 63);
    }

    /** Zipf(s=1.0) CDF over the bounded keyspace, for binary-search sampling. */
    private static final double[] ZIPF_CDF = buildZipfCdf();

    private static double[] buildZipfCdf() {
        double[] cdf = new double[BOUNDED_KEYSPACE];
        double sum = 0;
        for (int i = 0; i < cdf.length; i++) {
            sum += 1.0 / (i + 1);
            cdf[i] = sum;
        }
        for (int i = 0; i < cdf.length; i++) {
            cdf[i] /= sum;
        }
        return cdf;
    }

    private static int zipfSample(Random random) {
        int idx = Arrays.binarySearch(ZIPF_CDF, random.nextDouble());
        return idx >= 0 ? idx : -idx - 1;
    }

    private record BoundedCellResult(long hitPermille, long threadCpuNsPerOp, long processCpuNsPerOp,
            long gcMillis) {
    }

    @Test
    void benchBoundedContenders() throws Exception {
        List<String> report = new ArrayList<>();
        report.add("# Bounded-Contender-Report (CacheContenderBenchTest)");
        report.add("");
        report.add("mode=" + (FULL ? "full" : "smoke") + " rounds=" + ROUNDS + " cap=" + BOUNDED_CAP
                + " keyspace=" + BOUNDED_KEYSPACE + " opsPerThread=" + OPS_PER_THREAD);
        report.add("");
        for (boolean scanMix : new boolean[] {false, true}) {
            for (int threads : THREAD_COUNTS) {
                report.add("## " + (scanMix ? "H2 zipf+scan 90/10" : "H1 zipf") + " threads=" + threads);
                report.add("");
                report.add("| Variante | Hit-Rate% med | CPU-ns/op Thread med | CPU-ns/op Prozess med | GC-ms med |");
                report.add("|---|---|---|---|---|");
                Map<BoundedVariant, List<BoundedCellResult>> series =
                        new EnumMap<>(BoundedVariant.class);
                for (BoundedVariant variant : BoundedVariant.values()) {
                    series.put(variant, new ArrayList<>());
                }
                BoundedVariant[] variants = BoundedVariant.values();
                for (int round = 0; round < WARMUP_ROUNDS + ROUNDS; round++) {
                    boolean measured = round >= WARMUP_ROUNDS;
                    for (int i = 0; i < variants.length; i++) {
                        BoundedVariant variant = variants[(round + i) % variants.length];
                        BoundedCellResult result = runBoundedCell(variant, scanMix, threads);
                        if (measured) {
                            series.get(variant).add(result);
                        }
                    }
                }
                for (BoundedVariant variant : BoundedVariant.values()) {
                    List<BoundedCellResult> results = series.get(variant);
                    report.add("| " + variant
                            + " | " + (medianBounded(results, BoundedCellResult::hitPermille) / 10.0)
                            + " | " + medianBounded(results, BoundedCellResult::threadCpuNsPerOp)
                            + " | " + medianBounded(results, BoundedCellResult::processCpuNsPerOp)
                            + " | " + medianBounded(results, BoundedCellResult::gcMillis) + " |");
                }
                report.add("");
            }
        }
        report.add("blackhole=" + BLACKHOLE.get());
        Path out = Path.of("target", "cache-bench-bounded-report.md");
        Files.createDirectories(out.getParent());
        Files.write(out, report);
        System.out.println(String.join(System.lineSeparator(), report));
    }

    private BoundedCellResult runBoundedCell(BoundedVariant variant, boolean scanMix, int threads)
            throws Exception {
        SimpleCache<Integer, int[]> cache = createBounded(variant);
        long gcBefore = totalGcMillis();
        long processCpuBefore = processCpuNs();
        AtomicLong threadCpu = new AtomicLong();
        AtomicLong hits = new AtomicLong();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int seed = t;
            futures.add(pool.submit(() -> {
                ThreadMXBean bean = ManagementFactory.getThreadMXBean();
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                long cpu0 = bean.getCurrentThreadCpuTime();
                long localHits = 0;
                long acc = 0;
                int scanCursor = seed * (BOUNDED_KEYSPACE / Math.max(1, 8));
                Random random = new Random(42 + seed);
                for (int op = 0; op < OPS_PER_THREAD; op++) {
                    int index = (scanMix && op % 10 == 0)
                        ? (scanCursor++ % BOUNDED_KEYSPACE)
                        : zipfSample(random);
                    Integer key = index;
                    int[] value = cache.get(key);
                    if (value == null) {
                        cache.putIfAbsent(key, new int[keyWeight(index)]);
                    } else {
                        localHits++;
                        acc ^= value.length;
                    }
                }
                hits.addAndGet(localHits);
                BLACKHOLE.addAndGet(acc);
                threadCpu.addAndGet(bean.getCurrentThreadCpuTime() - cpu0);
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.MINUTES);
        }
        pool.shutdown();
        ForkJoinPool.commonPool().awaitQuiescence(5, TimeUnit.SECONDS);
        long processCpuNs = processCpuNs() - processCpuBefore;
        long gcMillis = totalGcMillis() - gcBefore;
        long totalOps = (long) threads * OPS_PER_THREAD;

        // weight-account drift detector for the hand-built contender
        if (cache instanceof OwnBoundedCache<Integer, int[]> own) {
            assertThat(own.weightUsed())
                .as("weight account within cap plus in-flight tolerance")
                .isLessThanOrEqualTo(BOUNDED_CAP + 8L * 64);
        }
        return new BoundedCellResult(
            hits.get() * 1000 / totalOps,
            threadCpu.get() / totalOps,
            Math.max(0, processCpuNs) / totalOps,
            gcMillis);
    }

    private static long medianBounded(List<BoundedCellResult> results,
            ToLongFunction<BoundedCellResult> metric) {
        long[] values = results.stream().mapToLong(metric).sorted().toArray();
        return values.length == 0 ? 0 : values[values.length / 2];
    }
}
