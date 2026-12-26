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
package org.eclipse.daanse.olap.fun;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Washington of Sales Ragged stands under USA through a hidden state. ParallelPeriod one country back walks down to
 * the cousin by the places among the siblings; the hidden member has none among the visible ones, so there is no
 * cousin and the answer is the null member -- the query failed with an internal error.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AParallelPeriodOverAHiddenMemberIsNullTest {

    @Test
    void theCousinOfWashingtonIsNull(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("WITH MEMBER [Measures].[N] AS"
                + " IIf(ParallelPeriod([Store].[Store].[Store Country], 1, [Store].[Store].[USA].[Washington]) IS NULL,"
                + " 1, 0) SELECT {[Measures].[N]} ON COLUMNS FROM [Sales Ragged]"));
        assertThat(((Number) result.getCell(new int[] { 0 }).getValue()).intValue()).isEqualTo(1);
    }
}
