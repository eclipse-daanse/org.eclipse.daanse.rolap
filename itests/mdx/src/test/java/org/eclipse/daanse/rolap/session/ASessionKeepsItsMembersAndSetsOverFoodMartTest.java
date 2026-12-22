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
package org.eclipse.daanse.rolap.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.SessionFormulas;
import org.eclipse.daanse.olap.api.query.component.CreateFormula;
import org.eclipse.daanse.olap.api.query.component.DropFormula;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.query.base.SessionFormulaCommands;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * CREATE MEMBER, CREATE SET and DROP over the relational source, as Analysis Services answers them: what a
 * session created is read by its later queries as if they had named it in WITH; a query's own member of the
 * same name wins, its own set of the same name is refused; a static set keeps what it held when it was
 * created, a dynamic one is worked out under each query's slicer; an object another one reads cannot be
 * dropped; another connection sees none of it. FoodMart's Sales cube has facts in 1997 only, and its Time
 * hierarchy has no All member, so the default context is 1997.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ASessionKeepsItsMembersAndSetsOverFoodMartTest {

    /** Parses a CREATE or DROP statement and runs it, as the XMLA connector runs it. */
    private static void statement(Connection connection, String text) {
        switch (connection.parseStatement(text)) {
        case CreateFormula create -> SessionFormulaCommands.create(connection, create, null);
        case DropFormula drop -> SessionFormulaCommands.drop(connection, drop, null);
        default -> throw new AssertionError("no CREATE or DROP: " + text);
        }
    }

    /** CREATE [DYNAMIC] MEMBER or SET of the cube Sales; the body begins with MEMBER or SET. */
    private static void create(Context<?> context, Connection connection, String body, boolean dynamic) {
        String kind = body.substring(0, body.indexOf(' '));
        statement(connection, "CREATE " + (dynamic ? "DYNAMIC " : "") + kind + " [Sales]." + body.substring(kind.length() + 1));
    }

    private static Result run(Connection connection, String mdx) {
        return connection.execute(connection.parseQuery(mdx));
    }

    private static double value(Result result) {
        return ((Number) result.getCell(new int[] { 0 }).getValue()).doubleValue();
    }

    private static List<String> rows(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.get(0).getName()).toList();
    }

    @Test
    void aMemberTheSessionCreatedIsReadByItsLaterQueriesAndByNoOtherConnection(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        create(context, connection, "MEMBER [Measures].[Twice] AS [Measures].[Unit Sales] * 2", false);

        assertThat(value(run(connection, "SELECT {[Measures].[Twice]} ON 0 FROM [Sales]"))).isEqualTo(533546.0);
        assertThat(value(run(connection,
                "WITH MEMBER [Measures].[Twice] AS 7 SELECT {[Measures].[Twice]} ON 0 FROM [Sales]")))
                .as("the query's own member wins").isEqualTo(7.0);

        Connection other = context.getConnectionWithDefaultRole();
        assertThatThrownBy(() -> run(other, "SELECT {[Measures].[Twice]} ON 0 FROM [Sales]"))
                .hasStackTraceContaining("Twice");
    }

    @Test
    void aStaticSetKeepsWhatItHeldAndADynamicOneFollowsTheSlicer(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        String sold = "Filter([Store].[Store].[Store Country].Members, [Measures].[Unit Sales] > 0)";
        create(context, connection, "SET [Sold Once] AS " + sold, false);
        create(context, connection, "SET [Sold Here] AS " + sold, true);

        String query = "SELECT {[Measures].[Unit Sales]} ON 0, %s ON 1 FROM [Sales] WHERE ([Time].[Time].[1998])";
        assertThat(rows(run(connection, query.formatted("[Sold Once]")))).containsExactly("USA");
        assertThat(rows(run(connection, query.formatted("[Sold Here]")))).isEmpty();
        assertThatThrownBy(() -> run(connection,
                "WITH SET [Sold Once] AS {} SELECT {[Measures].[Unit Sales]} ON 0, [Sold Once] ON 1 FROM [Sales]"))
                .hasStackTraceContaining("The 'Sold Once' named set cannot be created because a set with the same"
                        + " name already exists.");
    }

    /**
     * The catalog read anew: a connection the server opens afterwards for the same session reads the session's objects
     * against the new catalog, checks them there once, and the static set still holds what it held.
     */
    @Test
    void aCatalogReadAnewReadsTheSessionsObjectsAgain(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        create(context, connection, "SET [Sold Once] AS Filter([Store].[Store].[Store Country].Members,"
                + " [Measures].[Unit Sales] > 0)", false);
        create(context, connection, "MEMBER [Measures].[Twice] AS [Measures].[Unit Sales] * 2", false);
        SessionFormulas session = connection.getSessionFormulas();

        connection.getCacheControl(null).flushSchemaCache();
        Connection fresh = context.getConnectionWithDefaultRole();
        fresh.setSessionFormulas(session);
        assertThat(fresh.getCatalog()).as("read anew").isNotSameAs(connection.getCatalog());

        Result result = run(fresh, "SELECT {[Measures].[Twice]} ON 0, [Sold Once] ON 1 FROM [Sales]");
        assertThat(rows(result)).containsExactly("USA");
        assertThat(((Number) result.getCell(new int[] { 0, 0 }).getValue()).doubleValue()).isEqualTo(533546.0);
        assertThat(session.checkedAgainst("Sales")).isSameAs(fresh.getCatalog());
        assertThat(session.of("Sales")).hasSize(2);
    }

    @Test
    void anObjectAnotherReadsCannotBeDropped(Context<?> context) {
        Connection connection = context.getConnectionWithDefaultRole();
        create(context, connection, "SET [Two] AS {[Store].[Store].[USA].[CA], [Store].[Store].[USA].[OR]}", false);
        create(context, connection, "MEMBER [Measures].[Counted] AS Count([Two])", false);

        assertThat(value(run(connection, "SELECT {[Measures].[Counted]} ON 0 FROM [Sales]"))).isEqualTo(2.0);
        assertThatThrownBy(() -> statement(connection, "DROP SET [Sales].[Two]"))
                .hasMessage("Unable to drop the object 'Two', because it is referenced by at least one another"
                        + " object.");

        statement(connection, "DROP MEMBER [Sales].[Measures].[Counted]");
        statement(connection, "DROP SET [Sales].[Two]");
        assertThat(connection.getSessionFormulas().of("Sales")).isEmpty();
    }
}
