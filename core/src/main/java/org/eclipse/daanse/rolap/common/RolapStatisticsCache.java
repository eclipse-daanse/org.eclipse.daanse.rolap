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
 */

package org.eclipse.daanse.rolap.common;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;


import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.common.ExecuteDurationUtil;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.rolap.common.sqlbuild.DescribedRelations;
import org.eclipse.daanse.rolap.common.sqlbuild.JoinPlanner;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.sql.statement.api.Expressions;
import org.eclipse.daanse.sql.statement.api.From;
import org.eclipse.daanse.sql.statement.api.SelectStatementBuilder;
import org.eclipse.daanse.sql.statement.api.model.FromClause;
import org.eclipse.daanse.sql.statement.api.model.TableAlias;
import org.eclipse.daanse.rolap.sql.SqlStatisticsProviderNew;

import org.eclipse.daanse.rolap.common.catalog.SqlCatalog;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


/**
 * Provides and caches statistics.
 *
 * Wrapper around SqlStatisticsProviderNew (the SQL estimates of a table, query or column),
 * followed by a cache to store the results.
 */
public class RolapStatisticsCache {
    private static final Logger LOGGER =
        LoggerFactory.getLogger(RolapStatisticsCache.class);
    // the keys -- (schema, table, column), (schema, table), the probe's SQL -- name the database, not a star: one
    // cache per catalog, so a second cube over another fact table finds a count the first one read
    // (TestAggregationManager#testColumnCadinalityCache); Mondrian took this count from the shared
    // hierarchy's level
    private final SqlCatalog catalog;
    private final RelationalContext<?> context;
    // probes run OUTSIDE the map: SQL inside computeIfAbsent held the CHM
    // bin lock for the probe's duration, coupling every same-bin reader -
    // the cache manager's actor included - to a foreign probe's latency
    // (one half of a real deadlock cycle with the query-limit semaphore).
    // putIfAbsent keeps the first answer; duplicate concurrent probes are
    // accepted. -1 is cached so failed probes are not retried.
    private final Map<List<String>, Long> columnMap = new ConcurrentHashMap<>();
    private final Map<List<String>, Long> tableMap = new ConcurrentHashMap<>();
    // in-flight probes per map: single-flight without a bin lock -
    // concurrent cold callers of the SAME key wait on the probe's future,
    // readers of other keys never wait at all
    private final Map<List<String>, CompletableFuture<Long>> columnInflight =
        new ConcurrentHashMap<>();
    private final Map<List<String>, CompletableFuture<Long>> tableInflight =
        new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<Long>> queryInflight =
        new ConcurrentHashMap<>();

    /** The single fallback provider; probes are cold-only, no per-call list. */
    private static final List<SqlStatisticsProviderNew> FALLBACK_PROVIDERS =
        List.of(new SqlStatisticsProviderNew());
    private final Map<String, Long> queryMap = new ConcurrentHashMap<>();

    public RolapStatisticsCache(SqlCatalog catalog,
            RelationalContext<?> context) {
        this.catalog = catalog;
        this.context = context;
    }

    public void clear() {
        columnMap.clear();
        tableMap.clear();
        queryMap.clear();
    }

    /**
     * Cached probe: read, probe OUTSIDE the map, single-flight via the
     * in-flight future. Never runs SQL under a ConcurrentHashMap bin lock,
     * never fires the same probe twice concurrently (a cold level load
     * runs its count-distinct once) - and NEVER waits or probes on the
     * cache manager's thread: the probe path acquires the query-limit
     * semaphore whose holders block on that thread, so joining a foreign
     * probe there closes a real deadlock cycle. A cold miss on the actor
     * returns -1 (the established unknown sentinel) WITHOUT caching;
     * consumers degrade conservatively and the next query-thread call
     * probes normally. Note: a THROWING probe caches nothing either -
     * only a provider-returned -1 is cached (a dead target heals).
     */
    public static <K> long cached(Map<K, Long> map,
            Map<K, CompletableFuture<Long>> inflight, K key,
            LongSupplier probe) {
        final Long existing = map.get(key);
        if (existing != null) {
            return existing;
        }
        if (warnIfOnCacheManagerThread(key)) {
            return -1;
        }
        final CompletableFuture<Long> mine =
            new CompletableFuture<>();
        final CompletableFuture<Long> running =
            inflight.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.join();
            } catch (CompletionException e) {
                // hand waiters the same exception type the prober saw
                final Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                if (cause instanceof Error error) {
                    throw error;
                }
                throw e;
            }
        }
        // a loser of an earlier race may have published between our first
        // read and the slot claim - re-check before firing SQL
        final Long published = map.get(key);
        if (published != null) {
            mine.complete(published);
            inflight.remove(key, mine);
            return published;
        }
        try {
            final long rowCount = probe.getAsLong();
            map.put(key, rowCount);
            mine.complete(rowCount);
            return rowCount;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(key, mine);
        }
    }

    /**
     * Guard AND detector: a cold cardinality request on the cache
     * manager's thread means the preload in BatchingCellReader missed a
     * request. The caller returns the unknown sentinel instead of probing
     * or joining - the WARN names the gap so the preload can be fixed.
     */
    public static boolean warnIfOnCacheManagerThread(Object key) {
        if (Thread.currentThread().getName()
                .startsWith("daanse.rolap.agg.SegmentCacheManager$ACTOR")) {
            LOGGER.warn("cold cardinality probe on the cache manager thread - preload gap? key={}", key);
            return true;
        }
        return false;
    }

    public long getRelationCardinality(
        RelationalSource relation,
        String alias,
        long approxRowCount)
    {
        if (approxRowCount >= 0) {
            return approxRowCount;
        }
        if (relation instanceof RelationalSource.Table table && table.table() != null) {
            return getTableCardinality(DescribedRelations.schemaOf(table), table.table().name());
        } else {
            SelectStatementBuilder q = SelectStatementBuilder.create();
            FromClause from = DescribedRelations.from(relation);
            // Diagnostic provenance (rendered only when comments are on; never part of the executed
            // SQL): this whole-relation read is the statistics cache's row-count probe input — the
            // provider wraps it as `select count(*) from (<this>)`.
            q.header("table cardinality " + relationName(alias, from));
            q.footerComment("cardinality probe (count rows)");
            q.from(from);
            q.project(Expressions.star(), null);
            return getQueryCardinality(SqlRender.render(q.build(), context.getDialect()).sql());
        }
    }

    private long getTableCardinality(String schema, String tableName)
    {
        final List<String> key = Arrays.asList(schema, tableName);
        return cached(tableMap, tableInflight, key, () -> {
            long rowCount = -1;
            for (SqlStatisticsProviderNew statisticsProvider
                    : FALLBACK_PROVIDERS) {
                rowCount = statisticsProvider.getTableCardinality(
                    context,
                    schema,
                    tableName,
                    newExecution());
                if (rowCount >= 0) {
                    break;
                }
            }
            return rowCount;
        });
    }

    private ExecutionImpl newExecution() {
        return new ExecutionImpl(
            catalog.getInternalConnection().getInternalStatement(),
            ExecuteDurationUtil.executeDurationValue(
                catalog.getInternalConnection().getContext()));
    }

    private long getQueryCardinality(String sql) {
        return cached(queryMap, queryInflight, sql, () -> {
            long rowCount = -1;
            for (SqlStatisticsProviderNew statisticsProvider
                    : FALLBACK_PROVIDERS) {
                rowCount = statisticsProvider.getQueryCardinality(context, sql, newExecution());
                if (rowCount >= 0) {
                    break;
                }
            }
            return rowCount;
        });
    }

    public long getColumnCardinality(
        RelationalSource relation,
        SqlExpression expression,
        long approxCardinality)
    {
        if (approxCardinality >= 0) {
            return approxCardinality;
        }
        if (relation instanceof RelationalSource.Table table && table.table() != null
            && expression instanceof RolapColumn column)
        {
            return getColumnCardinality(
                DescribedRelations.schemaOf(table), table.table().name(),
                column.getName());
        } else {
            SelectStatementBuilder q = SelectStatementBuilder.create();
            FromClause from = DescribedRelations.from(relation);
            // Diagnostic provenance: the distinct-values read the statistics cache wraps as
            // `select count(*) from (<this>)` — a count-distinct probe for one column/expression.
            q.header("column cardinality " + columnName(expression, from));
            q.footerComment("cardinality probe (count distinct values)");
            q.distinct(true);
            q.from(from);
            q.project(JoinPlanner.expressionFor(expression), null);
            return getQueryCardinality(SqlRender.render(q.build(), context.getDialect()).sql());
        }
    }

    private long getColumnCardinality(
        String schema, String tableName,
        String column)
    {
        final List<String> key = Arrays.asList(schema, tableName, column);
        return cached(columnMap, columnInflight, key, () -> {
            long rowCount = -1;
            for (SqlStatisticsProviderNew statisticsProvider
                    : FALLBACK_PROVIDERS) {
                rowCount = statisticsProvider.getColumnCardinality(
                    context,
                    schema,
                    tableName,
                    column,
                    newExecution());
                if (rowCount >= 0) {
                    break;
                }
            }
            return rowCount;
        });
    }

    /** The provenance name for the row-count probe: the caller's alias, else the FROM base alias. */
    private static String relationName(String alias,
            FromClause from) {
        if (alias != null && !alias.isBlank()) {
            return alias;
        }
        TableAlias base =
                From.baseAlias(from);
        return base != null ? base.name() : "relation";
    }

    /** The provenance name for the count-distinct probe: table.column for a plain column, else the base alias. */
    private static String columnName(SqlExpression expression,
            FromClause from) {
        if (expression instanceof RolapColumn column) {
            return column.getTable() != null
                    ? column.getTable() + "." + column.getName() : column.getName();
        }
        return "expression on " + relationName(null, from);
    }

}
