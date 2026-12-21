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
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A calculated slicer member that aggregates a NonEmpty: the native read of the rows expands the member into its set,
 * the NonEmpty reads under the slicer and asked to expand the same member again -- the set was evaluated while it was
 * evaluated, and the query failed. The inner read declines now and the calc evaluates the NonEmpty.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASlicerMemberOverItsOwnNonEmptyTest {

    @Test
    void theRowsAreReadUnderTheMember(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("WITH MEMBER [Store Type].[Store Type].[C2] AS"
                + " Aggregate(NonEmpty([Store Type].[Store Type].[All Store Types].Children, {[Measures].[Warehouse Sales]}))"
                + " SELECT {[Measures].[Warehouse Sales]} ON COLUMNS, NON EMPTY [Time].[Time].[1997].Children ON ROWS"
                + " FROM [Warehouse] WHERE ([Store Type].[Store Type].[C2])"));
        assertThat(result.getAxes()[1].getPositions()).hasSize(4);
    }
}
