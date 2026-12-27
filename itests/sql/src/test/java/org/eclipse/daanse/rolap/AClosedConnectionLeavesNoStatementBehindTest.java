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
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;
import java.util.List;

/**
 * A ROLAP connection that closes leaves none of its statements in the context: parsing a query registers an internal
 * statement for it, which nobody closed, so every request the XMLA server answered -- a connection, a parse, a close --
 * kept one, with its query, for as long as the server ran.
 */
@RolapContextTest(FoodmartTestInstance.class)
class AClosedConnectionLeavesNoStatementBehindTest {

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    void theStatementOfAParseGoesWithItsConnection(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        connection.execute(connection.parseQuery("SELECT {[Measures].[Unit Sales]} ON 0 FROM [Sales]"));
        assertThat((List) ((Context) context).getStatements(connection)).isNotEmpty();
        connection.close();
        assertThat((List) ((Context) context).getStatements(connection)).isEmpty();
    }
}
