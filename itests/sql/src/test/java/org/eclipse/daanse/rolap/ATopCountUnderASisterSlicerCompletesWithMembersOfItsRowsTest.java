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
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * TopCount gives its count of members, the empty ones among them. Under a slicer on a sister hierarchy (Weekly beside
 * Time) the axis reads [Time].[Time].[Year].Members narrowed to the years that stand in rows with the slicer (auto-exists):
 * only 1997. The members TopCount completes its count with must be among them, or Tail picks a year the axis then
 * drops (no row instead of 1997).
 */
@RolapContextTest(FoodmartTestInstance.class)
class ATopCountUnderASisterSlicerCompletesWithMembersOfItsRowsTest {

    private static List<String> rows(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getAxes()[1].getPositions().stream()
                .map(position -> position.get(0).getUniqueName()).toList();
    }

    @Test
    void theLastOfTheTopYearsIsTheYearOfTheSlicer(Context<?> context) {
        assertThat(rows(context, "SELECT {[Measures].[Store Cost]} ON COLUMNS,"
                + " Tail(TopCount([Time].[Time].[Year].Members, 3, [Measures].[Store Cost]), 1) ON ROWS"
                + " FROM [Sales] WHERE ([Time].[Weekly].[1997].[1].[16])"))
                .containsExactly("[Time].[Time].[1997]");
    }

    @Test
    void theTopYearsAreTheYearsOfTheSlicer(Context<?> context) {
        assertThat(rows(context, "SELECT {[Measures].[Store Cost]} ON COLUMNS,"
                + " TopCount([Time].[Time].[Year].Members, 3, [Measures].[Store Cost]) ON ROWS"
                + " FROM [Sales] WHERE ([Time].[Weekly].[1997].[1].[16])"))
                .containsExactly("[Time].[Time].[1997]");
    }
}
