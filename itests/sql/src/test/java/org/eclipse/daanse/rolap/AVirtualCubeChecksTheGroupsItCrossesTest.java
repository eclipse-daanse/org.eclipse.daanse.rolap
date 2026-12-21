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

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * Months are reached by the sales and the warehouse, the promotion media by the sales alone. The native read of
 * Warehouse and Sales took the months of both and the media of the sales and crossed them: May with Product
 * Attachment and Radio, where neither the sales nor the warehouse have a value.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AVirtualCubeChecksTheGroupsItCrossesTest {

    @Test
    void onlyTheTuplesWithAValueStay(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        List<String> tuples = connection.execute(connection.parseQuery("SELECT {[Measures].[Sales Count],"
                + " [Measures].[Warehouse Profit]} ON COLUMNS, NonEmptyCrossJoin({[Time].[Time].[1997].[Q3].[9],"
                + " [Time].[Time].[1997].[Q2].[5]}, {[Promotion Media].[Promotion Media].[No Media] :"
                + " [Promotion Media].[Promotion Media].[Radio]}) ON ROWS FROM [Warehouse and Sales]"))
                .getAxes()[1].getPositions().stream()
                .map(position -> position.stream().map(Member::getName).toList().toString()).toList();
        assertThat(tuples).containsExactly("[9, No Media]", "[9, Product Attachment]", "[9, Radio]",
                "[5, No Media]");
    }
}
