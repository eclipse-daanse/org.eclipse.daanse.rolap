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
package org.eclipse.daanse.rolap.testkit.crosscheck;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.tutorial.parentchild.parentasleaf.ParentAsLeafTestInstance;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.junit.jupiter.api.Test;

/**
 * A parent-child hierarchy without a closure table whose facts sit on inner members too (tutorial
 * parentchild.parentasleaf: {@code 2} holds 101, its children {@code 2.1}/{@code 2.2} hold 102/103): an inner member
 * shows its own facts and those of every descendant, as Mondrian computes it (RolapParentChildMemberNoClosure:
 * Aggregate of the children and the data member) and SSAS shows it. Both trees answer so.
 */
class AParentWithoutClosureSumsItsDescendantsTest {

    @Test
    void anInnerMemberShowsItsOwnFactsAndThoseBelow() throws Exception {
        TestContext context = CrossCheck.rolapContext(new ParentAsLeafTestInstance());
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(
                "SELECT {[Measures].[Value]} ON 0, {[Dimension].[Hierarchy].[All], [Dimension].[Hierarchy].[1],"
                        + " [Dimension].[Hierarchy].[2], [Dimension].[Hierarchy].[2].[2.1], [Dimension].[Hierarchy].[3],"
                        + " [Dimension].[Hierarchy].[3].[3.1]} ON 1 FROM [Cube]"));
        double[] expected = { 1836, 100, 306, 102, 1430, 426 };
        for (int row = 0; row < expected.length; row++) {
            assertEquals(expected[row], ((Number) result.getCell(new int[] { 0, row }).getValue()).doubleValue(),
                    result.getAxes()[1].getPositions().get(row).get(0).getUniqueName());
        }
    }
}
