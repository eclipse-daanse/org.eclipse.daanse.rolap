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
package org.eclipse.daanse.rolap.common.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.eclipse.daanse.olap.key.BitKey;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.junit.jupiter.api.Test;

/** The DEBUG line when a cell request opens a new batch: the bit key, then each constrained column on its own line. */
class BatchLoaderDescriptionTest {

    @Test
    void aNewBatchNamesItsBitKeyAndColumns() {
        BitKey key = BitKey.Factory.makeBitKey(4);
        key.set(1);
        RolapStar.Column year = mock(RolapStar.Column.class);
        when(year.toString()).thenReturn("time_by_day.the_year");
        String line = BatchLoader.describeRequest(key, new RolapStar.Column[] { year });
        assertThat(line).startsWith("BatchingCellReader: bitkey=" + key).contains("  time_by_day.the_year");
    }
}
