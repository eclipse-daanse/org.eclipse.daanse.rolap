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
package org.eclipse.daanse.rolap.common.agg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.TreeSet;

import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.olap.spi.SegmentColumn;
import org.eclipse.daanse.olap.spi.SegmentHeader;
import org.eclipse.daanse.olap.util.ByteString;
import org.eclipse.daanse.rolap.aggregator.SumAggregator;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.star.StarColumnPredicate;
import org.eclipse.daanse.rolap.element.RolapColumn;
import org.junit.jupiter.api.Test;

/**
 * A segment describes itself (its toString, behind every log line that names a segment): its measure as the aggregate it
 * computes, then each constrained column with its constraint (reached through the log, tested beside the class).
 */
class SegmentDescriptionTest {

    @Test
    void aSegmentNamesItsMeasureAndEachConstrainedColumn() {
        RolapStar star = mock(RolapStar.class);
        RolapStar.Column year = mock(RolapStar.Column.class);
        when(year.getExpression()).thenReturn(new RolapColumn("time_by_day", "the_year"));
        when(year.getStar()).thenReturn(star);
        when(year.getTable()).thenReturn(mock(RolapStar.Table.class));
        when(star.getColumnCount()).thenReturn(2);
        RolapStar.Measure unitSales = mock(RolapStar.Measure.class);
        when(unitSales.getAggregator()).thenReturn(SumAggregator.INSTANCE);
        when(unitSales.getExpression()).thenReturn(new RolapColumn("sales_fact_1997", "unit_sales"));

        BitKey key = BitKey.Factory.makeBitKey(2);
        key.set(0);
        SegmentHeader header = new SegmentHeader("Schema", new ByteString("c".getBytes()), "Sales", "Unit Sales",
                List.of(new SegmentColumn("time_by_day.the_year", 1, new TreeSet<>(List.of(1997)))), List.of(),
                "sales_fact_1997", key, List.of());
        Segment segment = new Segment(star, key, new RolapStar.Column[] { year }, unitSales,
                new StarColumnPredicate[] { new ValueColumnPredicate(year, 1997) }, List.of(), List.of(), header);

        String described = segment.toString();
        assertThat(described).startsWith("Segment #").contains("measure=sum(sales_fact_1997.unit_sales)")
                .contains("time_by_day.the_year").contains("1997").doesNotContain("excluded=");
        assertThat(segment.toString()).as("described once").isSameAs(described);
    }
}
