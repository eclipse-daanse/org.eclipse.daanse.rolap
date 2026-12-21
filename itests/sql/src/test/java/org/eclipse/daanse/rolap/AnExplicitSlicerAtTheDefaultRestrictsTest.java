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
 * A slicer that names the default member of a hierarchy without an All member restricts the read to it: 1997 is the
 * default of Time, WHERE ([Time].[1997]) still keeps only the store states and pay types with salaries in 1997. The
 * native read dropped default members from its context (Mondrian, for a default beside a crossing over another year)
 * and read every year.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AnExplicitSlicerAtTheDefaultRestrictsTest {

    @Test
    void theCrossingHasTheTuplesOf1997(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("SELECT NonEmptyCrossJoin([Store].[Store]"
                + ".[Store State].Members, [Pay Type].[Pay Type].[All Pay Types].Children) ON COLUMNS FROM [HR]"
                + " WHERE ([Time].[Time].[1997])"));
        assertThat(result.getAxes()[0].getPositions()).hasSize(6);
        for (int i = 0; i < 6; i++) {
            assertThat(result.getCell(new int[] { i }).isNull()).isFalse();
        }
    }
}
