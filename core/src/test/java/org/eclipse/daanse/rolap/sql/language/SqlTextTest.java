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
package org.eclipse.daanse.rolap.sql.language;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The words of a text say whether it reads as SQL. */
class SqlTextTest {

    @ParameterizedTest
    @ValueSource(strings = { "SELECT name, id FROM customers WHERE id = 1", "select count(*) from sales",
            "INSERT INTO t VALUES (1)", "delete from t where id = 1",
            "WITH recent AS (SELECT * FROM sales) SELECT * FROM recent",
            "with t (a, b) as (select 1, 2) select a from t", "SELECT * XFROM $SYSTEM.X", "SELECT $SYSTEM.X FROM t",
            "// slashes too\nSELECT a FROM b", "/* a */ -- b\n// c\n  SELECT a FROM b", "/**/SELECT a FROM b" })
    void readsAsSql(String statement) {
        assertThat(SqlText.readsAsSql(statement)).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "SELECT * FROM $SYSTEM.DBSCHEMA_CATALOGS",
            "SELECT * FROM SYSTEMRESTRICTSCHEMA($SYSTEM.X, A = 'b')",
            "SELECT [Measures].Members ON COLUMNS FROM [Cube]", "SELECT {[Measures].[m]} ON ROWS FROM Sales",
            "select {m} on 0 from C", "SELECT FROM [Cube]", "WITH MEMBER [Measures].[m] AS 1 SELECT FROM [Cube]",
            "WITH SET [S] AS {} SELECT [S] ON 0 FROM [C]", "DRILLTHROUGH SELECT FROM [Cube]",
            "EXPLAIN PLAN FOR SELECT FROM [C]", "REFRESH CUBE [Cube]", "UPDATE CUBE [C] SET ([Measures].[m]) = 1",
            "BEGIN TRANSACTION", "GARBAGE IN", "/* never closed SELECT a FROM b", "-x\nSELECT a FROM b" })
    void readsAsAnotherLanguage(String statement) {
        assertThat(SqlText.readsAsSql(statement)).isFalse();
    }

    /** The limit of deciding by words: a bracketed table reads as a cube. */
    @ParameterizedTest
    @ValueSource(strings = "SELECT a FROM [table]")
    void aBracketedTableReadsAsMdx(String statement) {
        assertThat(SqlText.readsAsSql(statement)).isFalse();
    }
}
