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
 * An employee of the parent-child hierarchy stands for the employee and the staff below. A set of two such employees
 * in the slicer keeps the positions of both teams; the native read took the two employees' own keys and lost the
 * position only their staff hold.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASlicerSetOfManagersCountsTheirStaffTest {

    @Test
    void thePositionsOfBothTeamsStay(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("SELECT NON EMPTY [Position].[Position]"
                + ".[All Position].Children ON COLUMNS FROM [HR] WHERE {[Employees].[Employee].[Sheri Nowmer]"
                + ".[Derrick Whelply].[Pedro Castillo].[Charles Macaluso].[Barbara Wallin].[Bryan West],"
                + " [Employees].[Employee].[Sheri Nowmer].[Derrick Whelply].[Laurie Borges].[Cody Goldey]}"));
        assertThat(result.getAxes()[0].getPositions()).hasSize(3);
    }
}
