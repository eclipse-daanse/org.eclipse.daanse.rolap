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
package org.eclipse.daanse.rolap.common.catalog;

import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.sql.SortingDirection;
import org.eclipse.daanse.olap.metadata.model.AggregatorDef;
import org.eclipse.daanse.olap.metadata.relational.OrderedColumnDef;
import org.eclipse.daanse.olap.metadata.relational.PhysicalColumnDef;
import org.eclipse.daanse.rolap.aggregator.AvgAggregator;
import org.eclipse.daanse.rolap.aggregator.CountAggregator;
import org.eclipse.daanse.rolap.aggregator.DistinctCountAggregator;
import org.eclipse.daanse.rolap.aggregator.MaxAggregator;
import org.eclipse.daanse.rolap.aggregator.MinAggregator;
import org.eclipse.daanse.rolap.aggregator.SumAggregator;
import org.eclipse.daanse.rolap.aggregator.extra.BitAggAggregator;
import org.eclipse.daanse.rolap.aggregator.extra.ListAggAggregator;
import org.eclipse.daanse.rolap.aggregator.extra.NoneAggregator;
import org.eclipse.daanse.rolap.aggregator.extra.NthValueAggregator;
import org.eclipse.daanse.rolap.aggregator.extra.PercentileAggregator;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BitAggType;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.PercentType;

/**
 * The SQL family's aggregators for the description's: the ones that render SQL, as
 * {@code AggregationFactoryImpl} picks them for the mapping's measures.
 */
final class SqlAggregators {

    private SqlAggregators() {
    }

    /** The family's aggregator for a description's; none for the kinds the family does not read yet. */
    static Optional<Aggregator> standard(AggregatorDef def) {
        if (def instanceof AggregatorDef.Standard standard) {
            return Optional.of(switch (standard) {
            case SUM -> SumAggregator.INSTANCE;
            case COUNT -> CountAggregator.INSTANCE;
            case MIN -> MinAggregator.INSTANCE;
            case MAX -> MaxAggregator.INSTANCE;
            case AVG -> AvgAggregator.INSTANCE;
            case DISTINCT_COUNT -> DistinctCountAggregator.INSTANCE;
            case NONE -> NoneAggregator.INSTANCE;
            });
        }
        // the aggregators over ordered values, as AggregationFactoryImpl makes them of the mapping's measures: the
        // order columns under their table's name
        return switch (def) {
        case AggregatorDef.TextAgg text -> Optional.of(new ListAggAggregator(
                text.distinct(), text.separator(), ordered(text.orderBy()), text.coalesce(), text.onOverflowTruncate()));
        case AggregatorDef.NthValue nth -> Optional.of(new NthValueAggregator(
                nth.ignoreNulls(), nth.n(), ordered(nth.orderBy())));
        case AggregatorDef.BitAgg bit -> Optional.of(new BitAggAggregator(
                bit.not(), BitAggType.valueOf(bit.operation().name())));
        case AggregatorDef.Percentile percentile -> Optional.of(
                new PercentileAggregator(percentile.continuous()
                        ? PercentType.CONT
                        : PercentType.DISC,
                        percentile.fraction(), percentile.column() == null ? null : ordered(percentile.column())));
        default -> Optional.empty(); // a custom aggregator: the connector refuses one
        };
    }

    private static List<RolapColumn> ordered(
            List<OrderedColumnDef> columns) {
        return columns.stream().map(SqlAggregators::ordered).toList();
    }

    private static RolapColumn ordered(
            OrderedColumnDef column) {
        String table = column.column() instanceof PhysicalColumnDef physical
                && physical.table() != null ? physical.table().name() : null;
        return new RolapColumn(table, column.column().name(),
                SortingDirection.valueOf(column.direction().name()));
    }

    static Aggregator of(AggregatorDef def) {
        return standard(def).orElseThrow(() -> new UnsupportedOperationException(
                "The star binder knows no aggregator " + def.name() + " yet"));
    }
}
