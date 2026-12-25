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
package org.eclipse.daanse.rolap.common.star;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.olap.spi.SegmentColumn;
import org.eclipse.daanse.olap.spi.SegmentHeader;
import org.eclipse.daanse.olap.util.ByteString;
import org.junit.jupiter.api.Test;

/**
 * The explanations the cache logs at DEBUG (daanse.cache.explain): a bit key as the columns it names, a segment as its
 * measure, fact and the form of each constraint, a rollup request as its coordinates. The tests run without a logging
 * backend, so the call sites never render them there; the class is tested beside itself.
 */
class BitKeyExplainTest {

    @Test
    void aBitKeyNamesItsColumnsAndDegradesForBitsTheStarDoesNotKnow() {
        RolapStar.Column country = mock(RolapStar.Column.class);
        when(country.genericSql()).thenReturn("store.store_country");
        RolapStar star = mock(RolapStar.class);
        when(star.getColumnCount()).thenReturn(1);
        when(star.getColumn(0)).thenReturn(country);
        BitKey key = BitKey.Factory.makeBitKey(8);
        key.set(0);
        key.set(5);

        assertThat(BitKeyExplain.explain(star, key)).isEqualTo("{store.store_country#0, ?#5}");
    }

    @Test
    void aSegmentShowsTheFormOfEachConstraint() {
        BitKey key = BitKey.Factory.makeBitKey(3);
        key.set(0);
        key.set(1);
        key.set(2);
        SegmentHeader header = new SegmentHeader("Schema", new ByteString("c".getBytes()), "Sales", "Unit Sales",
                List.of(new SegmentColumn("time.the_year", 2, new TreeSet<>(List.of(1997))),
                        new SegmentColumn("store.store_state", 10, new TreeSet<>(List.of("CA", "OR", "WA"))),
                        new SegmentColumn("customer.gender", 2, null)),
                List.of(), "sales_fact_1997", key, List.of());

        assertThat(BitKeyExplain.explain(header)).isEqualTo(
                "Unit Sales@sales_fact_1997 {time.the_year=1997, store.store_state=in(3 values), customer.gender=*}");
    }

    @Test
    void aRollupRequestShowsItsCoordinates() {
        Map<String, Comparable> coordinates = new LinkedHashMap<>();
        coordinates.put("time.the_year", 1997);
        coordinates.put("store.store_state", "CA");
        assertThat(BitKeyExplain.explain(coordinates)).isEqualTo("{time.the_year=1997, store.store_state=CA}");
    }
}
