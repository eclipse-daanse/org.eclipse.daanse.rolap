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

import org.junit.jupiter.api.Test;

/** The DEBUG line before a statement runs (daanse.sql): one-line SQL stays inline, formatted SQL starts on its own line. */
class SqlStatementDescriptionTest {

    @Test
    void oneLineSqlStaysInlineAndFormattedSqlStartsOnItsOwnLine() {
        assertThat(SqlStatement.describeExecution(7, "select 1")).isEqualTo("7: SqlStatement: executing sql [select 1]");
        assertThat(SqlStatement.describeExecution(8, "select\n  1"))
                .isEqualTo("8: SqlStatement: executing sql [\nselect\n  1]");
    }
}
