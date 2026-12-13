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
package org.eclipse.daanse.rolap.testkit.difference;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.rolap.testkit.difference.Outcome.CellValue;
import org.eclipse.daanse.rolap.testkit.difference.Outcome.Kind;
import org.junit.jupiter.api.Test;

class OutcomeTest {

    private static CellValue number(double value, String formatted) {
        return new CellValue(null, value, formatted);
    }

    /** Two columns (a, b) and two rows (x, y), cells row by row. */
    private static Outcome grid(List<String> columns, List<String> rows, CellValue... cells) {
        return new Outcome(null, List.of(columns, rows), List.of(cells));
    }

    @Test
    void theSameAnswerIsNoDifference() {
        Outcome one = grid(List.of("a", "b"), List.of("x", "y"), number(1, "1"), number(2, "2"), number(3, "3"),
                number(4, "4"));
        assertThat(one.against(grid(List.of("a", "b"), List.of("x", "y"), number(1, "1"), number(2, "2"),
                number(3, "3"), number(4, "4")))).isNull();
    }

    @Test
    void aSumInAnotherOrderIsTheSameNumber() {
        Outcome one = new Outcome(null, List.of(List.of("a")), List.of(number(0.1 + 0.2, "0.3")));
        Outcome two = new Outcome(null, List.of(List.of("a")), List.of(number(0.3, "0.3")));
        assertThat(one.against(two)).isNull();
    }

    @Test
    void anotherValueIsAValueDifferenceAndSaysWhere() {
        Outcome one = grid(List.of("a", "b"), List.of("x", "y"), number(1, "1"), number(2, "2"), number(3, "3"),
                number(4, "4"));
        Outcome two = grid(List.of("a", "b"), List.of("x", "y"), number(1, "1"), number(2, "2"), number(3, "3"),
                number(5, "5"));
        assertThat(one.against(two).kind()).isEqualTo(Kind.VALUE);
        assertThat(one.against(two).where()).contains("[1, 1]").contains("(b | y)");
    }

    @Test
    void theSameValueShownOtherwiseIsAFormatDifference() {
        Outcome one = new Outcome(null, List.of(List.of("a")), List.of(number(1, "1.00")));
        Outcome two = new Outcome(null, List.of(List.of("a")), List.of(number(1, "1")));
        assertThat(one.against(two).kind()).isEqualTo(Kind.FORMAT);
    }

    @Test
    void theSameCellsInAnotherOrderAreAnOrderDifference() {
        Outcome one = grid(List.of("a", "b"), List.of("x", "y"), number(1, "1"), number(2, "2"), number(3, "3"),
                number(4, "4"));
        Outcome rowsSwapped = grid(List.of("a", "b"), List.of("y", "x"), number(3, "3"), number(4, "4"),
                number(1, "1"), number(2, "2"));
        assertThat(one.against(rowsSwapped).kind()).isEqualTo(Kind.ORDER);
    }

    @Test
    void anotherOrderWithAnotherValueIsAValueDifference() {
        Outcome one = grid(List.of("a", "b"), List.of("x", "y"), number(1, "1"), number(2, "2"), number(3, "3"),
                number(4, "4"));
        Outcome rowsSwapped = grid(List.of("a", "b"), List.of("y", "x"), number(3, "3"), number(4, "4"),
                number(1, "1"), number(9, "9"));
        assertThat(one.against(rowsSwapped).kind()).isEqualTo(Kind.VALUE);
    }

    @Test
    void anotherPositionIsAnAxisDifference() {
        Outcome one = new Outcome(null, List.of(List.of("a", "b")), List.of(number(1, "1"), number(2, "2")));
        Outcome two = new Outcome(null, List.of(List.of("a", "c")), List.of(number(1, "1"), number(2, "2")));
        assertThat(one.against(two).kind()).isEqualTo(Kind.AXIS);
    }

    @Test
    void failuresAreTheSameByClassAndMessage() {
        Outcome one = Outcome.failed(new IllegalStateException("no", new RuntimeException("the cause")));
        Outcome two = Outcome.failed(new IllegalStateException("other", new RuntimeException("the cause")));
        assertThat(one.failure()).isEqualTo("RuntimeException: the cause");
        assertThat(one.against(two)).isNull();
        Outcome answered = new Outcome(null, List.of(List.of("a")), List.of(number(1, "1")));
        assertThat(one.against(answered).kind()).isEqualTo(Kind.FAILURE);
    }

    @Test
    void anErrorCellIsTheSameByClassAndMessage() {
        Outcome one = new Outcome(null, List.of(List.of("a")), List.of(new CellValue("ArithmeticException: / by zero", null, null)));
        Outcome two = new Outcome(null, List.of(List.of("a")), List.of(new CellValue("ArithmeticException: / by zero", null, null)));
        Outcome value = new Outcome(null, List.of(List.of("a")), List.of(number(1, "1")));
        assertThat(one.against(two)).isNull();
        assertThat(one.against(value).kind()).isEqualTo(Kind.FAILURE);
    }

    @Test
    void aTimeLimitSaysNothingAboutTheStatement() {
        assertThat(Outcome.failed(new RuntimeException("Query timeout of 30 seconds reached")).ranOutOfTime()).isTrue();
        assertThat(Outcome.failed(new RuntimeException("Member not found")).ranOutOfTime()).isFalse();
    }
}
