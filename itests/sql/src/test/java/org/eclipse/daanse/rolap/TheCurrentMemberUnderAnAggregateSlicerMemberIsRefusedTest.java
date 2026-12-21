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
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A calculated slicer member that aggregates a range of stores stands for that set: SSAS refuses CurrentMember under it
 * ("the coordinate... contains a set", e2a) as an error of the cell that asks, and
 * so does Daanse -- with the expression cache and without it. Without the cache the formula answered 0.
 */
@RolapContextTest(FoodmartTestInstance.class)
class TheCurrentMemberUnderAnAggregateSlicerMemberIsRefusedTest {

    private static final String MDX = "WITH MEMBER [Measures].[F1] AS"
            + " Rank([Store].[Store].CurrentMember, Ascendants([Store].[Store].[USA]))"
            + " MEMBER [Store].[Store].[C2] AS Aggregate({[Store].[Store].[USA].[CA] : [Store].[Store].[Canada].[BC]})"
            + " SELECT {[Measures].[F1]} ON COLUMNS FROM [Store] WHERE ([Store].[Store].[C2])";

    private static void refused(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        try {
            Cell cell = connection.execute(connection.parseQuery(MDX))
                    .getCell(new int[] { 0 });
            assertThat(cell.isError()).isTrue();
            assertThat(((Throwable) cell.getValue()).getMessage()).contains("[Store].[Store]").contains("contains a set");
        } finally {
            connection.close();
        }
    }

    @Test
    void withTheExpressionCache(Context<?> context) {
        refused(context);
    }

    @Test
    void withoutTheExpressionCache(Context<?> context) {
        AbstractBasicContext<?> basic = (AbstractBasicContext<?>) context;
        basic.putConfigValue(ConfigConstants.ENABLE_EXP_CACHE, false);
        try {
            refused(context);
        } finally {
            basic.putConfigValue(ConfigConstants.ENABLE_EXP_CACHE, true);
        }
    }
}
