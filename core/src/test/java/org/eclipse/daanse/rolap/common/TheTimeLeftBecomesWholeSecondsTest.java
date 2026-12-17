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
 *   SmartCity Jena, Stefan Bischof - initial
 */
package org.eclipse.daanse.rolap.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

/**
 * The time left of a budget becomes a JDBC query timeout in whole seconds, rounded up and never zero, as zero would
 * mean no timeout at all.
 */
class TheTimeLeftBecomesWholeSecondsTest {

    @Test
    void aPartOfASecondIsRoundedUp() {
        assertThat(SqlStatement.queryTimeoutSeconds(Duration.ofMillis(1))).isEqualTo(1);
        assertThat(SqlStatement.queryTimeoutSeconds(Duration.ofMillis(1001))).isEqualTo(2);
        assertThat(SqlStatement.queryTimeoutSeconds(Duration.ofSeconds(20))).isEqualTo(20);
    }

    @Test
    void nothingLeftIsStillOneSecond() {
        assertThat(SqlStatement.queryTimeoutSeconds(Duration.ZERO)).isEqualTo(1);
        assertThat(SqlStatement.queryTimeoutSeconds(Duration.ofMillis(-500))).isEqualTo(1);
    }

    @Test
    void aVeryLongBudgetStaysAnInt() {
        assertThat(SqlStatement.queryTimeoutSeconds(Duration.ofDays(100_000))).isEqualTo(Integer.MAX_VALUE);
    }
}
