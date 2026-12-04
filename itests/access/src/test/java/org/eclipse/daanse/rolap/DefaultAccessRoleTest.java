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
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.daanse.rolap.DefaultAccessRoleCatalog.CUBE;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.assertions.Mdx;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.daanse.rolap.testkit.junit.api.Roles;
import org.junit.jupiter.api.Test;

/**
 * A catalog whose default access role sees nothing: it is the role of a caller that names none, and only that.
 * A caller with a role of its own reads with that role, and the engine's own readers see the whole catalog.
 */
@RolapContextTest(value = DefaultAccessRoleCatalog.GuestByDefault.class, dbScope = DbScope.PER_CLASS)
class DefaultAccessRoleTest {

    @Test
    void aStoredMeasureIsFoundByName(@Roles(DefaultAccessRoleCatalog.ANALYST) Connection connection) {
        Result result = Mdx.executeQuery(connection, "SELECT [Measures].[Amount] ON 0 FROM [Sales]");

        assertThat(number(result, 0)).isEqualTo(49);
    }

    @Test
    void aMemberIsFoundByName(@Roles(DefaultAccessRoleCatalog.ANALYST) Connection connection) {
        Result result = Mdx.executeQuery(connection,
                "SELECT [Measures].[Amount] ON 0, {[Store].[Store].[Jena]} ON 1 FROM [Sales]");

        assertThat(number(result, 0, 0)).isEqualTo(42);
    }

    @Test
    void aCalculatedMeasureOfTheCubeAnswers(@Roles(DefaultAccessRoleCatalog.ANALYST) Connection connection) {
        Result result = Mdx.executeQuery(connection, "SELECT [Measures].[Amount Doubled] ON 0 FROM [Sales]");

        assertThat(number(result, 0)).isEqualTo(98);
    }

    @Test
    void aCalculatedMemberOfTheQueryAnswers(@Roles(DefaultAccessRoleCatalog.ANALYST) Connection connection) {
        Result result = Mdx.executeQuery(connection, """
                WITH MEMBER [Store].[Store].[Jena and Munich] AS
                  Aggregate({[Store].[Store].[Jena], [Store].[Store].[Munich]})
                SELECT [Measures].[Amount] ON 0, {[Store].[Store].[Jena and Munich]} ON 1 FROM [Sales]""");

        assertThat(number(result, 0, 0)).isEqualTo(49);
    }

    @Test
    void severalMembersOfOneParentLoadInOneRequest(@Roles(DefaultAccessRoleCatalog.ANALYST) Connection connection) {
        Result result = Mdx.executeQuery(connection, """
                SELECT [Measures].[Amount] ON 0,
                  {[Store].[Store].[Jena], [Store].[Store].[Munich]} ON 1 FROM [Sales]""");

        assertThat(number(result, 0, 0)).isEqualTo(42);
        assertThat(number(result, 0, 1)).isEqualTo(7);
    }

    @Test
    void aCallerWithoutARoleGetsTheDefaultRole(Context<?> context) {
        Connection connection = context.getConnection(new ConnectionProps(List.of()));

        assertThat(connection.getRole()).isSameAs(connection.getCatalog().lookupRole(DefaultAccessRoleCatalog.GUEST));
        assertThat(connection.getCatalogReader().getCubes()).isEmpty();
        assertThatThrownBy(() -> Mdx.executeQuery(connection, "SELECT [Measures].[Amount] ON 0 FROM [Sales]"))
                .hasMessageContaining("cube 'Sales' not found");
    }

    @Test
    void theCatalogsOwnReaderSeesEveryCube(@Roles(DefaultAccessRoleCatalog.GUEST) Connection connection) {
        assertThat(names(connection.getCatalog().getCatalogReaderWithDefaultRole().getCubes())).containsExactly(CUBE);
    }

    @Test
    void aReaderWithoutAccessControlSeesEveryCube(@Roles(DefaultAccessRoleCatalog.GUEST) Connection connection) {
        CatalogReader reader = connection.getCatalogReader();

        assertThat(reader.getCubes()).isEmpty();
        assertThat(names(reader.withoutAccessControl().getCubes())).containsExactly(CUBE);
    }

    @Test
    @RolapContextTest(value = DefaultAccessRoleCatalog.ForeignDefault.class, dbScope = DbScope.PER_TEST)
    void aDefaultRoleTheCatalogDoesNotHaveIsNamedWhenTheCatalogLoads(Context<?> context) {
        assertThatThrownBy(() -> context.getConnection(new ConnectionProps(List.of(DefaultAccessRoleCatalog.ANALYST))))
                .satisfies(e -> assertThat(messages(e)).anySatisfy(message -> assertThat(message)
                        .contains("'" + DefaultAccessRoleCatalog.VISITOR + "'")
                        .contains("owned or imported")));
    }

    private static double number(Result result, int... coordinates) {
        return ((Number) result.getCell(coordinates).getValue()).doubleValue();
    }

    private static List<String> names(List<? extends Cube> cubes) {
        return cubes.stream().map(OlapElement::getName).toList();
    }

    private static List<String> messages(Throwable thrown) {
        List<String> messages = new ArrayList<>();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            messages.add(String.valueOf(t.getMessage()));
        }
        return messages;
    }
}
