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
 * A constant orders nothing: {@code TopCount(S, n, 50000)} is the first n of S in their order, as {@code Head(S, n)},
 * which SSAS answers too ({@code TopCount([Product].[Category].[Category].Members, 2, 50000)} gives the
 * set's first two categories). Read natively the constant went behind ORDER BY, where SQL reads a
 * number as the position of a column.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ATopCountByAConstantKeepsTheSetOrderTest {

    private static List<String> rows(Connection connection, String set) {
        Result result = connection.execute(
                connection.parseQuery("SELECT {} ON COLUMNS, " + set + " ON ROWS FROM [Store]"));
        return result.getAxes()[1].getPositions().stream()
                .map(position -> position.stream().map(Member::getUniqueName).toList().toString()).toList();
    }

    @Test
    void aNumberAsTheOrderGivesTheFirstMembers(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        List<String> head = rows(connection, "Head([Store Type].[Store Type].[All Store Types].Children, 2)");
        assertThat(head).hasSize(2);
        assertThat(rows(connection, "TopCount([Store Type].[Store Type].[All Store Types].Children, 2, 50000)"))
                .isEqualTo(head);
        connection.close();
    }

    @Test
    void anArithmeticOfNumbersAsTheOrderGivesTheFirstMembers(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        List<String> head = rows(connection, "Head([Store Type].[Store Type].[All Store Types].Children, 3)");
        assertThat(rows(connection, "TopCount([Store Type].[Store Type].[All Store Types].Children, 3, 1 + 2)"))
                .isEqualTo(head);
        connection.close();
    }
}
