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
package org.eclipse.daanse.rolap.drill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.rolap.api.relational.SqlStatementI;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.CellSet;
import org.eclipse.daanse.olap.api.result.DrillThroughRows;
import org.eclipse.daanse.olap.result.CellImpl;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * The rows behind a cell of a relational catalog come from a JDBC statement and are read through the same interface as
 * the rows of any other source: the columns by their labels, a value by a 0-based index (JDBC counts from 1), a JDBC
 * failure as an engine error with its message, a statement that has not run refused by name; and the cell hands them
 * out as a JDBC result set of the same shape. FoodMart, Store 2 in Bellingham in January 1997.
 */
@RolapContextTest(FoodmartTestInstance.class)
class TheRowsBehindARelationalCellTest {

    private static final String UNIT_SALES = "SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales]"
            + " WHERE ([Store].[USA].[WA].[Bellingham].[Store 2], [Time].[1997].[Q1].[1])";

    private static List<String> labels(ResultSet rows) throws SQLException {
        ResultSetMetaData meta = rows.getMetaData();
        List<String> labels = new ArrayList<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            labels.add(meta.getColumnLabel(i));
        }
        return labels;
    }

    private static Cell unitSales(Connection connection) {
        return connection.execute(connection.parseQuery(UNIT_SALES)).getCell(new int[] { 0 });
    }

    @Test
    void theRowsAreReadByLabelAndByAnIndexCountedFromZero(Context<?> context) throws Exception {
        try (DrillThroughRows rows = unitSales(context.getConnectionWithDefaultRole()).drillThroughInternal(5, 0,
                List.of(), false, null)) {
            assertThat(rows).isInstanceOf(SqlStatementI.class);
            ResultSet jdbc = ((SqlStatementI) rows).getResultSet();
            List<String> labels = labels(jdbc);
            assertThat(rows.getColumnNames()).isEqualTo(labels).contains("Unit Sales");
            assertThat(rows.next()).isTrue();
            for (int i = 0; i < labels.size(); i++) {
                assertThat(rows.getValue(i)).as(labels.get(i)).isEqualTo(jdbc.getObject(i + 1));
            }
            Throwable failure = catchThrowable(() -> rows.getValue(labels.size()));
            assertThat(failure).isInstanceOf(OlapRuntimeException.class).hasCauseInstanceOf(SQLException.class);
            assertThat(failure.getMessage()).isNotBlank();
        }
    }

    @Test
    void aStatementThatHasNotRunIsRefusedByName() {
        SqlStatementI notRun = new SqlStatementI() {
            @Override
            public void execute() {
            }

            @Override
            public void close() {
            }

            @Override
            public ResultSet getResultSet() {
                return null;
            }

            @Override
            public ResultSet getWrappedResultSet() {
                return null;
            }
        };
        assertThatThrownBy(notRun::next).isInstanceOf(OlapRuntimeException.class).hasMessageContaining("has not run");
        assertThatThrownBy(notRun::getColumnNames).isInstanceOf(OlapRuntimeException.class)
                .hasMessageContaining("has not run");
    }

    /** The cell's JDBC view of its rows has the shape of the rows: the same labels, the same first row. */
    @Test
    void theCellHandsTheRowsOutAsAResultSetOfTheSameShape(Context<?> context) throws Exception {
        Connection connection = context.getConnectionWithDefaultRole();
        CellSet cellSet = connection.createStatement().executeQuery(UNIT_SALES);
        try (ResultSet jdbc = ((CellImpl) cellSet.getCell(List.of(0))).drillThrough();
                DrillThroughRows rows = unitSales(connection).drillThroughInternal(-1, -1, new ArrayList<>(), false,
                        null)) {
            assertThat(labels(jdbc)).isEqualTo(rows.getColumnNames());
            assertThat(jdbc.next()).isTrue();
            assertThat(rows.next()).isTrue();
            for (int i = 0; i < rows.getColumnNames().size(); i++) {
                assertThat(jdbc.getObject(i + 1)).as(rows.getColumnNames().get(i)).isEqualTo(rows.getValue(i));
            }
        } finally {
            cellSet.close();
        }
    }
}
