/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (c) 2002-2020 Hitachi Vantara.
 * All Rights Reserved.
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

package org.eclipse.daanse.rolap.common.agg;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.daanse.olap.api.cache.CacheCommand;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.execution.ExecutionContext;
import org.eclipse.daanse.olap.common.ExecutionConfig;
import org.eclipse.daanse.olap.execution.ExecutionImpl;
import org.eclipse.daanse.rolap.api.RolapContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

class SegmentCacheManagerTest {

  @Mock private RolapContext context;
  private ExecutionContext executionContext = new ExecutionImpl( null, Optional.empty() ).asContext();
  private ExecutorService executor = Executors.newFixedThreadPool( 15 );

    @BeforeEach void beforeEach() throws Exception {
    MockitoAnnotations.openMocks( this );
    // Thread counts and the two cache switches are read through getConfig();
    // the four values this test wants are exactly the defaults.
    when(context.getConfig()).thenReturn(ExecutionConfig.DEFAULTS);
  }

  @Test
  void commandExecution() throws Exception {
    CountDownLatch latch = new CountDownLatch( 1 );
    SegmentCacheManager man = new SegmentCacheManager( context );
    man.execute( new MockCommand( latch::countDown ) );

    latch.await( 2000, TimeUnit.MILLISECONDS );
      assertThat(latch.getCount()).isEqualTo(0);
  }

  @Test
  void shutdownEndOfQueue() throws Exception {
    BlockingQueue<Object> execResults = new ArrayBlockingQueue<>( 10 );
    SegmentCacheManager man = new SegmentCacheManager( context );
    // Wait until every worker thread has entered man.execute() before kicking off
    // shutdown; otherwise the executor's threads can race and schedule shutdown
    // before some workers reach the actor queue, causing spurious
    // "Actor queue already shut down" failures.
    CountDownLatch entered = new CountDownLatch( 10 );
    for ( int i = 0; i < 10; i++ ) {
      executor.submit( () -> {
        entered.countDown();
        try {
          putInQueue( execResults, man.execute( new MockCommand( this::sleep ) ) );
        } catch ( RuntimeException re ) {
          putInQueue( execResults, re );
        }
      } );
    }
    assertThat( entered.await( 5, TimeUnit.SECONDS ) ).isTrue();
    // tiny grace to let each worker put its command on the actor queue before
    // shutdown is enqueued.
    Thread.sleep( 100 );
    executor.submit( man::shutdown );
    List<Object> results = new ArrayList<>();
    // collect the results. All should have completed successfully with "done".
    // Commands take ~100ms each; allow generous slack per poll for sequential actor draining.
    for ( int i = 0; i < 10; i++ ) {
      Object val = execResults.poll( 5000, TimeUnit.MILLISECONDS );
        assertThat(val).isEqualTo("done");
      results.add( val );
    }
      assertThat(results.size()).isEqualTo(10);

  }

  @Test
  void shutdownMiddleOfQueue() throws Exception {
    BlockingQueue<Object> execResults = new ArrayBlockingQueue( 20 );

    SegmentCacheManager man = new SegmentCacheManager( context );
    // submit 2 commands and wait until at least one runs on the actor —
    // otherwise shutdown can win the pool race and reject all 20
    CountDownLatch firstRunning = new CountDownLatch( 1 );
    for ( int i = 0; i < 2; i++ ) {
      executor.submit( () -> {
        try {
          putInQueue( execResults, man.execute( new MockCommand( () -> {
            firstRunning.countDown();
            sleep();
          } ) ) );
        } catch ( RuntimeException re ) {
          putInQueue( execResults, re );
        }
      } );
    }
    assertThat( firstRunning.await( 5, TimeUnit.SECONDS ) ).isTrue();
    // submit shutdown
    executor.submit( man::shutdown );
    // submit 18 commands post-shutdown
    executeNtimes( execResults, man, 18 );

    // gather results.  There should be 20 full results, with those following shutdown containing an exception.
    List<Object> results = new ArrayList<>();
    for ( int i = 0; i < 20; i++ ) {
      results.add( execResults.poll( 2000, TimeUnit.MILLISECONDS ) );
    }
      assertThat(results.size()).isEqualTo(20);
      assertThat(results.getFirst()).isEqualTo("done");
      assertThat(results.get(19)).isInstanceOf(OlapRuntimeException.class);
  }

  private void executeNtimes( BlockingQueue<Object> queue, SegmentCacheManager man, int n ) {
    for ( int i = 0; i < n; i++ ) {
      executor.submit( () ->
      {
        try {
          putInQueue( queue, man.execute( new MockCommand( this::sleep ) ) );
        } catch ( RuntimeException re ) {
          putInQueue( queue, re );
        }

      } );
    }
  }

  private void putInQueue( BlockingQueue<Object> queue, Object object ) {
    try {
      queue.put( object );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException( e );
    }
  }

  @SuppressWarnings( "java:S2925" ) // using sleep here to simulate long running command
  private void sleep() {
    try {
      Thread.sleep( 100 );
    } catch ( InterruptedException e ) {
      throw new IllegalStateException( e );
    }
  }

  private class MockCommand implements CacheCommand<Object> {
    private final Runnable runnable;

    MockCommand( Runnable runnable ) {
      this.runnable = runnable;
    }

    @Override public ExecutionContext getExecutionContext() {
      return executionContext;
    }

    @Override public Object call() {
      runnable.run();
      return "done";
    }
  }
}
