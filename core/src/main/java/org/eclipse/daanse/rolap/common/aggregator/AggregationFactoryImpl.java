/*
* Copyright (c) 2025 Contributors to the Eclipse Foundation.
*
* This program and the accompanying materials are made
* available under the terms of the Eclipse Public License 2.0
* which is available at https://www.eclipse.org/legal/epl-2.0/
*
* SPDX-License-Identifier: EPL-2.0
*
* Contributors:
*   SmartCity Jena - initial
*/
package org.eclipse.daanse.rolap.common.aggregator;

import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.NamedColumnSet;
import org.eclipse.daanse.olap.api.agg.AggregationFactory;
import org.eclipse.daanse.olap.api.aggregator.Aggregator;
import org.eclipse.daanse.olap.api.aggregator.CustomAggregatorFactory;
import org.eclipse.daanse.olap.api.sql.SortingDirection;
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
import org.eclipse.daanse.rolap.mapping.model.database.relational.OrderedColumn;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.AvgMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BitAggMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.CountMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.CustomMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MaxMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MinMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.NoneMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.NthAggMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.PercentileMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.TextAggMeasure;

public class AggregationFactoryImpl implements AggregationFactory{

    private List<CustomAggregatorFactory> customAggregators;

    public AggregationFactoryImpl(List<CustomAggregatorFactory> customAggregators) {
        this.customAggregators = customAggregators;
    }

    @Override
    public Aggregator getAggregator(Object measure) {
        return switch (measure) {
            case SumMeasure i -> SumAggregator.INSTANCE;
            case MaxMeasure i -> MaxAggregator.INSTANCE;
            case MinMeasure i -> MinAggregator.INSTANCE;
            case AvgMeasure i  -> AvgAggregator.INSTANCE;
            case CountMeasure i -> getCountAggregator(i);
            case TextAggMeasure i -> getListAggAggregator(i);
            case NoneMeasure i -> NoneAggregator.INSTANCE;
            case BitAggMeasure i -> getBitAggAggregator(i);
            case PercentileMeasure i -> getPercentileAggregator(i);
            case CustomMeasure i -> findCustomAggregator(i);
            case NthAggMeasure i -> getNthValueAggregator(i);
            default -> throw new RuntimeException("Incorect aggregation type");
        };
    }

    private Aggregator getCountAggregator(CountMeasure i) {
        return (i.isDistinct() ? DistinctCountAggregator.INSTANCE : CountAggregator.INSTANCE);
    }

    private Aggregator getListAggAggregator(TextAggMeasure i) {
        return new ListAggAggregator(i.isDistinct(), i.getSeparator(), getOrderedColumns(i.getOrderByColumns()), i.getCoalesce(), i.getOnOverflowTruncate());
    }

    private Aggregator getNthValueAggregator(NthAggMeasure i) {
        return new NthValueAggregator(i.isIgnoreNulls(), i.getN(),
                getOrderedColumns(i.getOrderByColumns()));
    }

    private Aggregator getPercentileAggregator(PercentileMeasure measure) {
    	OrderedColumn oc = measure.getColumn();
            return new PercentileAggregator(measure.getPercentType(), measure.getPercentile(),
                    new RolapColumn(((NamedColumnSet) oc.getColumn().getOwner()).getName(), oc.getColumn().getName(), SortingDirection.valueOf(oc.getDirection().name())));
    }

    private Aggregator getBitAggAggregator(BitAggMeasure measure) {
        return new BitAggAggregator(measure.isNot(), measure.getAggType());
    }

    private List<RolapColumn> getOrderedColumns(List<? extends OrderedColumn> orderByColumns) {
        if (orderByColumns != null) {
            return orderByColumns.stream().map(oc -> new RolapColumn(((NamedColumnSet) oc.getColumn().getOwner()).getName(), oc.getColumn().getName(), SortingDirection.valueOf(oc.getDirection().name()))).toList();
        }
        return List.of();
    }

    private Aggregator findCustomAggregator(CustomMeasure i) {
        Optional<CustomAggregatorFactory> oAggregator = customAggregators.stream().filter(ca -> i.getName().equals(ca.getName())).findAny();
        if (oAggregator.isPresent()) {
            List<Object> l = (i.getColumns() == null) ? List.of() : i.getColumns().stream().map(Object.class::cast).toList();
            return oAggregator.get().getAggregator(i.getTemplate(), i.getProperties(), l);
            //TODO not use object
        }
        throw new RuntimeException("Custom aggregator with name " + i.getName() + "not found");
    }
}
