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
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
    // The order is held at points of the run, not by a grace of 100 ms: the first command holds the actor, the nine
    // others are taken onto its queue (their callers wait on the answer), and only then the shutdown comes. Every
    // command taken before the shutdown runs to its end.
    CountDownLatch firstRunning = new CountDownLatch( 1 );
    CountDownLatch releaseFirst = new CountDownLatch( 1 );
    List<Thread> callers = new ArrayList<>();
    callers.add( caller( execResults, man, () -> {
      firstRunning.countDown();
      await( releaseFirst );
    } ) );
    assertThat( firstRunning.await( 5, TimeUnit.SECONDS ) ).isTrue();
    for ( int i = 1; i < 10; i++ ) {
      Thread caller = caller( execResults, man, this::sleep );
      awaitIn( caller, TAKEN );
      callers.add( caller );
    }
    Thread shutdown = Thread.ofPlatform().start( man::shutdown );
    awaitIn( shutdown, ACTOR_CLOSED );
    releaseFirst.countDown();

    List<Object> results = new ArrayList<>();
    for ( int i = 0; i < 10; i++ ) {
      results.add( execResults.poll( 5000, TimeUnit.MILLISECONDS ) );
    }
    assertThat( results ).hasSize( 10 ).containsOnly( "done" );
    for ( Thread caller : callers ) {
      caller.join( 5000 );
    }
    shutdown.join( 5000 );
  }

  @Test
  void shutdownMiddleOfQueue() throws Exception {
    BlockingQueue<Object> execResults = new ArrayBlockingQueue<>( 20 );
    SegmentCacheManager man = new SegmentCacheManager( context );
    // Held at points of the run, not by time: under the load of a chain the shutdown, handed to the pool before the
    // eighteen late commands, ran after them, every command was taken and the last answer was "done". The
    // first command holds the actor, the second waits on its queue, the shutdown has closed the actor, then the eighteen.
    AtomicInteger ran = new AtomicInteger();
    CountDownLatch firstRunning = new CountDownLatch( 1 );
    CountDownLatch releaseFirst = new CountDownLatch( 1 );
    Thread first = caller( execResults, man, () -> {
      firstRunning.countDown();
      await( releaseFirst );
      ran.incrementAndGet();
    } );
    assertThat( firstRunning.await( 5, TimeUnit.SECONDS ) ).isTrue();
    Thread second = caller( execResults, man, ran::incrementAndGet );
    awaitIn( second, TAKEN );
    Thread shutdown = Thread.ofPlatform().start( man::shutdown );
    awaitIn( shutdown, ACTOR_CLOSED );
    for ( int i = 0; i < 18; i++ ) {
      executor.submit( () -> {
        try {
          putInQueue( execResults, man.execute( new MockCommand( ran::incrementAndGet ) ) );
        } catch ( RuntimeException refused ) {
          // what the actor had run when the refusal came
          putInQueue( execResults, List.of( refused, ran.get() ) );
        }
      } );
    }
    releaseFirst.countDown();

    List<Object> results = new ArrayList<>();
    for ( int i = 0; i < 20; i++ ) {
      results.add( execResults.poll( 5000, TimeUnit.MILLISECONDS ) );
    }
    assertThat( results ).hasSize( 20 ).filteredOn( "done"::equals ).hasSize( 2 );
    // a command after the shutdown is refused, and the refusal answers after the work taken before it
    assertThat( results ).filteredOn( List.class::isInstance ).hasSize( 18 ).allSatisfy( refusal -> {
      assertThat( ( (List<?>) refusal ).get( 0 ) ).isInstanceOf( OlapRuntimeException.class );
      assertThat( ( (List<?>) refusal ).get( 1 ) ).isEqualTo( 2 );
    } );
    assertThat( ran.get() ).as( "none of the eighteen ran" ).isEqualTo( 2 );
    first.join( 5000 );
    second.join( 5000 );
    shutdown.join( 5000 );
  }

  /** A caller on its own thread waits on the answer of a command the actor has taken onto its queue. */
  private static final String TAKEN = "java.util.concurrent.FutureTask.get";

  /** The shutdown has closed the actor to new commands and waits for its queue to drain. */
  private static final String ACTOR_CLOSED = "java.util.concurrent.ThreadPoolExecutor.awaitTermination";

  /** Runs {@code body} as a command on the actor from a thread of its own; the answer goes to {@code queue}. */
  private Thread caller( BlockingQueue<Object> queue, SegmentCacheManager man, Runnable body ) {
    return Thread.ofPlatform().start( () -> {
      try {
        putInQueue( queue, man.execute( new MockCommand( body ) ) );
      } catch ( RuntimeException re ) {
        putInQueue( queue, re );
      }
    } );
  }

  /** Waits until {@code thread} stands in {@code frame}: a point of its run, not a time. */
  private static void awaitIn( Thread thread, String frame ) throws InterruptedException {
    long until = System.nanoTime() + TimeUnit.SECONDS.toNanos( 5 );
    while ( Arrays.stream( thread.getStackTrace() )
        .noneMatch( element -> frame.equals( element.getClassName() + "." + element.getMethodName() ) ) ) {
      if ( System.nanoTime() > until ) {
        throw new AssertionError( thread.getName() + " never stood in " + frame );
      }
      Thread.sleep( 1 );
    }
  }

  private static void await( CountDownLatch latch ) {
    try {
      latch.await( 10, TimeUnit.SECONDS );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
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
