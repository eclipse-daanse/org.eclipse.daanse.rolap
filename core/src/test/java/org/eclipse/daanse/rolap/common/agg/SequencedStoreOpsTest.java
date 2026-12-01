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
package org.eclipse.daanse.rolap.common.agg;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.eclipse.daanse.olap.util.ByteString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The store operations still in flight under a segment's id: a reader that finds a header in the index and misses its
 * body waits for them, so the put the load queued after it published the header has run when the reader asks again.
 */
class SequencedStoreOpsTest {

    private static final ByteString SEGMENT = new ByteString(new byte[] { 1, 2, 3 });

    private ExecutorService executor;

    @BeforeEach
    void startExecutor() {
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopExecutor() {
        executor.shutdownNow();
    }

    @Test
    void aPutQueuedBeforeTheReaderHasRunWhenItsWaitEnds() throws Exception {
        SequencedStoreOps ops = new SequencedStoreOps(executor);
        Map<ByteString, String> store = new ConcurrentHashMap<>();
        CountDownLatch slow = new CountDownLatch(1);
        assertThat(ops.inFlight(SEGMENT)).as("nothing queued yet").isNull();

        ops.sequenced(SEGMENT, () -> {
            await(slow);
            return store.put(SEGMENT, "body");
        });
        CompletableFuture<?> inFlight = ops.inFlight(SEGMENT);
        assertThat(inFlight).as("the put is in flight").isNotNull();
        assertThat(store).as("the body has not reached the store").isEmpty();

        slow.countDown();
        inFlight.get(10, TimeUnit.SECONDS);
        assertThat(store).as("the body, once the wait ended").containsEntry(SEGMENT, "body");
        assertThat(awaitNoneInFlight(ops)).as("a drained chain names nothing in flight").isTrue();
    }

    @Test
    void aFailedOperationEndsTheWaitWithoutAFailure() throws Exception {
        SequencedStoreOps ops = new SequencedStoreOps(executor);
        CountDownLatch slow = new CountDownLatch(1);
        ops.sequenced(SEGMENT, () -> {
            await(slow);
            throw new IllegalStateException("the store refused the put");
        });
        CompletableFuture<?> inFlight = ops.inFlight(SEGMENT);
        slow.countDown();
        assertThat(inFlight.get(10, TimeUnit.SECONDS)).as("the wait ends, the reader then misses the body").isNull();
    }

    @Test
    void theWaitCoversEveryOperationQueuedBeforeIt() throws Exception {
        SequencedStoreOps ops = new SequencedStoreOps(executor);
        Map<ByteString, String> store = new ConcurrentHashMap<>();
        CountDownLatch slow = new CountDownLatch(1);
        ops.sequenced(SEGMENT, () -> {
            await(slow);
            return store.put(SEGMENT, "body");
        });
        ops.sequenced(SEGMENT, () -> store.remove(SEGMENT));
        CompletableFuture<?> inFlight = ops.inFlight(SEGMENT);
        slow.countDown();
        inFlight.get(10, TimeUnit.SECONDS);
        assertThat(store).as("the remove queued after the put has run too: the body is gone").isEmpty();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never released the operation");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static boolean awaitNoneInFlight(SequencedStoreOps ops) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            if (ops.inFlight(SEGMENT) == null) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }
}
