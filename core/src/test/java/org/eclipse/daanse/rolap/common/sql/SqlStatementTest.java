/*
// This software is subject to the terms of the Eclipse Public License v1.0
// Agreement, available at the following URL:
// http://www.eclipse.org/legal/epl-v10.html.
// You must accept the terms of that agreement to use this software.
//
// Copyright (C) 2015-2017 Hitachi Vantara and others
// All Rights Reserved.
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.rolap.common.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.api.execution.QueryCanceledException;
import org.eclipse.daanse.olap.api.execution.QueryTimeoutException;
import org.eclipse.daanse.olap.api.monitor.EventBus;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.olap.execution.AbstractStatement;
import org.eclipse.daanse.rolap.common.SqlStatement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.concurrent.Semaphore;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.mockito.Mockito;

/**
 * @author Andrey Khayrutdinov
 */
class SqlStatementTest {

  private EventBus monitor;
  private RelationalContext context;
  private Connection rolapConnection;
  private AbstractStatement statMock;
  private ExecutionImpl execution;
  private ExecutionContext executionContext;
  private SqlStatement statement;

    @BeforeEach void beforeEach() {
    monitor = mock(EventBus.class);

    context = mock(RelationalContext.class);
    when(context.getMonitor()).thenReturn(monitor);
    when(context.getDataSource()).thenReturn(null);

    rolapConnection = mock(Connection.class);
    when(rolapConnection.getContext()).thenReturn(context);

    statMock = mock(AbstractStatement.class);
    when(statMock.getDaanseConnection()).thenReturn(rolapConnection);

    execution = new ExecutionImpl(statMock, Optional.empty());
    execution = spy(execution);
    doThrow(new QueryCanceledException("Query canceled"))
            .when(execution).checkCancelOrTimeout();

    executionContext = execution.asContext();
    // the context holds the execution it was made from, not the spy: without this the stubbed check never runs
    executionContext.setExecution(execution);

    statement = new SqlStatement(context, "sql", null, 0, 0, executionContext, 0, 0, null);
    statement = spy(statement);
  }

  @Test
  void printingNilDurationIfCancelledBeforeStart() throws Exception {
    ExecutionContext.where(executionContext, () -> {
      try {
        statement.execute();
      } catch (Exception e) {
        Throwable cause = e.getCause();
        if (!(cause instanceof QueryCanceledException)) {
          String message = "Expected QueryCanceledException but caught "
            + ((cause == null) ? null : cause.getClass().getSimpleName());
            fail(message, e);
        }
      }

      verify(statement).formatTimingStatus(eq(Duration.ZERO), anyInt());
    });
  }

  /**
   * A statement that fails while its execution has run out of time fails with the timeout, the SQL error attached: Derby
   * closes the result set of a cancelled statement, and the query reported "ResultSet not open".
   */
  @Test
  void aStatementThatFailsAfterItsTimeRanOutReportsTheTimeout() throws Exception {
    when(context.getQueryLimitSemaphore()).thenReturn(new Semaphore(1));
    DataSource dataSource = mock(DataSource.class);
    when(dataSource.getConnection()).thenThrow(new SQLException("ResultSet not open"));
    when(context.getDataSource()).thenReturn(dataSource);
    Mockito.doNothing().doThrow(new QueryTimeoutException("Query timeout of 1 ms reached"))
        .when(execution).checkCancelOrTimeout();
    Mockito.doReturn(true).when(execution).isCancelOrTimeout();

    ExecutionContext.where(executionContext, () -> assertThatThrownBy(statement::execute)
        .isInstanceOf(QueryTimeoutException.class)
        .satisfies(e -> assertThat(e.getSuppressed()).anySatisfy(
            s -> assertThat(s).hasStackTraceContaining("ResultSet not open"))));
  }

}
