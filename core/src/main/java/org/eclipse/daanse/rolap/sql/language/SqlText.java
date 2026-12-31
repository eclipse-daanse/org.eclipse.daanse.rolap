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

import java.util.Locale;
import java.util.regex.Pattern;

import org.eclipse.daanse.olap.query.base.StatementRouter;

/** Whether a text reads as SQL, decided by its words before any parser sees it. */
final class SqlText {

    private static final Pattern COMMON_TABLE_EXPRESSION = Pattern.compile(
            // the name plain, "quoted" or [bracketed]; MDX never follows WITH with a bare name and AS (
            "WITH\\s+(RECURSIVE\\s+)?(?!MEMBER\\b|SET\\b|CELL\\b|CALCULATED\\b)([A-Z_][A-Z0-9_]*|\"[^\"]+\"|\\[[^\\]]+\\])\\s*(\\([^)]*\\)\\s*)?AS\\s*\\(");

    private SqlText() {
        // static access only
    }

    static boolean readsAsSql(String statement) {
        if (StatementRouter.classify(statement) == StatementRouter.Kind.DMV) {
            return false;
        }
        String upper = StatementRouter.withoutLeadingComments(statement).toUpperCase(Locale.ROOT);
        // WITH x AS (SELECT ...) is a common table expression; MDX follows WITH with MEMBER, SET, CELL or CALCULATED
        if (COMMON_TABLE_EXPRESSION.matcher(upper).lookingAt()) {
            return true;
        }
        if (upper.startsWith("SELECT")) {
            // an MDX SELECT names axes (ON COLUMNS, ON 0) or a bracketed cube; a SQL SELECT does neither
            return !(upper.contains(" ON 0") || upper.contains(" ON 1") || upper.contains(" ON COLUMNS")
                    || upper.contains(" ON ROWS") || upper.contains("FROM ["));
        }
        return upper.startsWith("INSERT") || upper.startsWith("DELETE");
    }
}
