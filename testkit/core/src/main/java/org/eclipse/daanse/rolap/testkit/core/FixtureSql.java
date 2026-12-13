/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.testkit.core;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * SQL a test writes by hand, with its identifiers in double quotes as the standard writes them, turned into the
 * quoting of the database it runs on: MySQL and MariaDB quote with backticks and read a double quote as the start of
 * a string. Only for text whose string literals hold no double quote.
 */
public final class FixtureSql {

    private FixtureSql() {
    }

    /** The text with every double quote replaced by the identifier quote of the connection's database. */
    public static String quoted(Connection jdbc, String standard) throws SQLException {
        String quote = jdbc.getMetaData().getIdentifierQuoteString();
        return quote == null || quote.isBlank() || "\"".equals(quote) ? standard : standard.replace("\"", quote);
    }

    /** As {@link #quoted(Connection, String)}, for the connection of a statement. */
    public static String quoted(Statement statement, String standard) throws SQLException {
        return quoted(statement.getConnection(), standard);
    }
}
