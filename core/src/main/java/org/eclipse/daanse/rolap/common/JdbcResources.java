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

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Gives back what a statement holds of a database. */
public final class JdbcResources {

    private JdbcResources() {
        // static access only
    }

    /**
     * Closes a result set, its statement and a connection, every one of them whatever the others do; {@code null} is
     * nothing to close. Without a statement given, the result set's own is closed.
     *
     * @return the first failure, {@code null} when there was none
     */
    public static SQLException close(ResultSet resultSet, Statement statement, Connection connection) {
        SQLException first = null;
        Statement open = statement;
        if (resultSet != null) {
            try {
                if (open == null) {
                    open = resultSet.getStatement();
                }
                resultSet.close();
            } catch (Exception e) {
                first = new SQLException(e);
            }
        }
        for (AutoCloseable resource : new AutoCloseable[] { open, connection }) {
            if (resource != null) {
                try {
                    resource.close();
                } catch (Exception e) {
                    first = first == null ? new SQLException(e) : first;
                }
            }
        }
        return first;
    }
}
