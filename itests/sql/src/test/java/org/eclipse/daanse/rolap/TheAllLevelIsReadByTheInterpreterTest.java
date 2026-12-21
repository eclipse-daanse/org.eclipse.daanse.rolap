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
 * A set on the all level -- {@code [(All)].Members}, {@code Descendants(m, [(All)])} -- has no column and one member,
 * so the native readers (cross join, filter, top count) leave it to the interpreter. Read natively it gave a cross join
 * without the all row, a filter whose SQL selected nothing, and a top count joined to the time table twice. The answers
 * are the interpreter's, which SSAS gives too: {@code Filter([Product].[Category].[(All)].Members, 10000 > 100)} is the
 * all member.
 */
@RolapContextTest(FoodmartTestInstance.class)
class TheAllLevelIsReadByTheInterpreterTest {

    private static List<String> rows(Result result) {
        return result.getAxes()[1].getPositions().stream()
                .map(position -> String.join(" × ", position.stream().map(m -> m.getUniqueName()).toList()))
                .toList();
    }

    @Test
    void aNonEmptyCrossJoinKeepsTheAllRow(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("""
                SELECT {[Measures].[Unit Sales]} ON COLUMNS,
                NonEmptyCrossJoin([Promotion Media].[Promotion Media].[(All)].Members,
                  {[Promotions].[Promotions].[All Promotions]}) ON ROWS
                FROM [Sales]"""));
        assertThat(rows(result)).containsExactly(
                "[Promotion Media].[Promotion Media].[All Media] × [Promotions].[Promotions].[All Promotions]");
        assertThat(((Number) result.getCell(new int[] { 0, 0 }).getValue()).doubleValue()).isEqualTo(266773.0);
        connection.close();
    }

    @Test
    void aFilterOnTheAllLevelGivesTheAllMember(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("""
                SELECT {} ON COLUMNS,
                Filter([Store Type].[Store Type].[(All)].Members, 10000 > 100) ON ROWS
                FROM [Store]"""));
        assertThat(rows(result)).containsExactly("[Store Type].[Store Type].[All Store Types]");
        connection.close();
    }

    @Test
    void aTopCountOnTheAllLevelAggregatesTheAllMember(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery("""
                WITH MEMBER [Measures].[F1] AS
                  Aggregate(TopCount([Store Type].[Store Type].[(All)].Members, 5, [Measures].[Unit Sales]),
                    [Measures].[Customer Count])
                SELECT {[Measures].[F1]} ON COLUMNS
                FROM [Sales Ragged]"""));
        assertThat(result.getCell(new int[] { 0 }).isError()).as(result.getCell(new int[] { 0 }).getFormattedValue())
                .isFalse();
        assertThat(((Number) result.getCell(new int[] { 0 }).getValue()).doubleValue()).isEqualTo(5581.0);
        connection.close();
    }
}
