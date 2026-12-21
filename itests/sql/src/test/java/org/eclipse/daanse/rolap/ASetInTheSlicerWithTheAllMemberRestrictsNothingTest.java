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
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A set in the slicer that holds the All member of a hierarchy stands for all of it: {Store 16, All Stores} restricts
 * nothing, and a crossing under it is the crossing without it. The native read left the All member out and read
 * Store 16 alone.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASetInTheSlicerWithTheAllMemberRestrictsNothingTest {

    private static final String CROSSING = "SELECT NON EMPTY NonEmptyCrossJoin({[Education Level].[Education Level]"
            + ".[High School Degree], [Education Level].[Education Level].[Graduate Degree]}, [Store Size in SqFt]"
            + ".[Store Size in SQFT].[Store Sqft].Members) ON COLUMNS FROM [Sales Ragged]";

    private static List<String> columns(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getAxes()[0].getPositions().stream()
                .map(position -> String.join(" x ", position.stream().map(Member::getUniqueName).toList())).toList();
    }

    @Test
    void theCrossingIsTheOneWithoutTheSlicer(Context<?> context) {
        List<String> without = columns(context, CROSSING);
        assertThat(columns(context, CROSSING + " WHERE {[Store].[Store].[USA].[WA].[Spokane].[Store 16],"
                + " [Store].[Store].[All Stores]}")).hasSizeGreaterThan(2).containsExactlyElementsOf(without);
    }
}
