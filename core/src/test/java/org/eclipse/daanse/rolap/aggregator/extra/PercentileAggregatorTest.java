/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.aggregator.extra;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.sql.SortingDirection;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.eclipse.daanse.sql.statement.api.expression.SqlExpression;
import org.junit.jupiter.api.Test;

/** The percentile renders the order of its column as the column gives it. */
class PercentileAggregatorTest {

    private static SqlExpression.ExtraAggregate.Spec.Percentile spec(PercentileAggregator aggregator) {
        return (SqlExpression.ExtraAggregate.Spec.Percentile) ((SqlExpression.ExtraAggregate) aggregator.toNode(null))
                .spec();
    }

    @Test
    void aDescendingColumnOrdersThePercentileDescending() {
        PercentileAggregator aggregator = new PercentileAggregator(true, 0.5,
                new RolapColumn("sales", "amount", SortingDirection.DESC));
        assertThat(spec(aggregator).descending()).isTrue();
        assertThat(spec(aggregator).continuous()).isTrue();
    }

    @Test
    void anAscendingColumnOrdersItAscending() {
        PercentileAggregator aggregator = new PercentileAggregator(false, 0.5,
                new RolapColumn("sales", "amount", SortingDirection.ASC));
        assertThat(spec(aggregator).descending()).isFalse();
        assertThat(spec(aggregator).continuous()).isFalse();
    }
}
