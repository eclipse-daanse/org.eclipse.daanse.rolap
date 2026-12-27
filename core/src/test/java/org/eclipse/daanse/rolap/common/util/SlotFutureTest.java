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
package org.eclipse.daanse.rolap.common.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/**
 * The slot a segment body is waited for in (SegmentCacheIndexImpl) is a Future: a cancelled one says so and its get
 * throws CancellationException, as java.util.concurrent.Future requires -- it handed out null before.
 */
class SlotFutureTest {

    @Test
    void aCancelledSlotIsDoneAndItsGetThrows() throws Exception {
        SlotFuture<String> slot = new SlotFuture<>();
        assertThat(slot.cancel(true)).isTrue();
        assertThat(slot.isCancelled()).isTrue();
        assertThat(slot.isDone()).isTrue();
        assertThat(slot.cancel(true)).as("a second cancel finds it done").isFalse();
        assertThatThrownBy(slot::get).isInstanceOf(CancellationException.class);
        assertThatThrownBy(() -> slot.get(1, TimeUnit.SECONDS)).isInstanceOf(CancellationException.class);
    }

    @Test
    void aFilledSlotCannotBeCancelled() throws Exception {
        SlotFuture<String> slot = new SlotFuture<>();
        slot.put("body");
        assertThat(slot.cancel(true)).isFalse();
        assertThat(slot.isCancelled()).isFalse();
        assertThat(slot.get()).isEqualTo("body");
    }
}
