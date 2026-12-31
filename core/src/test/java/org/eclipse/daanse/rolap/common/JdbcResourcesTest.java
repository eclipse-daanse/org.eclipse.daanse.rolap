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
package org.eclipse.daanse.rolap.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.junit.jupiter.api.Test;

/** Everything is closed, whatever fails on the way. */
class JdbcResourcesTest {

    private final ResultSet rows = mock(ResultSet.class);
    private final Statement statement = mock(Statement.class);
    private final Connection connection = mock(Connection.class);

    @Test
    void theStatementOfTheRowsIsClosedWithThem() throws Exception {
        when(rows.getStatement()).thenReturn(statement);

        assertThat((Throwable) JdbcResources.close(rows, null, connection)).isNull();

        verify(rows).close();
        verify(statement).close();
        verify(connection).close();
    }

    @Test
    void theFirstFailureIsToldAndTheRestIsClosed() throws Exception {
        SQLException first = new SQLException("rows");
        doThrow(first).when(rows).close();
        doThrow(new SQLException("statement")).when(statement).close();

        assertThat((Throwable) JdbcResources.close(rows, statement, connection)).hasCause(first);

        verify(statement).close();
        verify(connection).close();
    }

    @Test
    void nothingGivenIsNothingToClose() {
        assertThat((Throwable) JdbcResources.close(null, null, null)).isNull();
    }
}
