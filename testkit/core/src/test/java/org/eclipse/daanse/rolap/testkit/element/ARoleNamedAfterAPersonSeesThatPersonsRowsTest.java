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
package org.eclipse.daanse.rolap.testkit.element;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * A role per person, on the relational art.
 *
 * <p>Nothing carries a caller's identity into a query -- the connection is named a set of roles, and the
 * role names are all it has. So the person is the role: a role {@code anna} grants what Anna may see, a role
 * {@code bodo} what Bodo may. Named together, as a caller standing in for both would, the roles add up,
 * which is what a union of roles is for.
 */
class ARoleNamedAfterAPersonSeesThatPersonsRowsTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static TestContext context;

    @BeforeAll
    static void start() throws Exception {
        ActiveDatabase db = DATABASES.activate("CitiesUnderSeveralRoles");
        CitiesUnderSeveralRolesCatalogSupplier supplier = new CitiesUnderSeveralRolesCatalogSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
        CitiesUnderSeveralRolesCatalogSupplier.insertRows(db.dataSource());
        context = new TestContext(db.dataSource(), db.dialect(), supplier);
    }

    private static final String CITIES =
            "SELECT {[Measures].[Sold]} ON 0, [Geo].[Geo].[DE].Children ON 1 FROM [Sales]";
    private static final String COUNTRY =
            "SELECT {[Measures].[Sold]} ON 0, {[Geo].[Geo].[DE]} ON 1 FROM [Sales]";

    private static Result run(String mdx, String... roles) {
        Connection connection = ((Context<?>) context).getConnection(new ConnectionProps(List.of(roles)));
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> rowNames(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.getFirst().getName()).toList();
    }

    private static Object firstValue(Result result) {
        return result.getCell(new int[] { 0, 0 }).getValue();
    }

    @Test
    void annaSeesHerCityAndNobodyElses() {
        Result cities = run(CITIES, CitiesUnderSeveralRolesCatalogSupplier.ROLE_ANNA);

        assertThat(rowNames(cities)).containsExactly("Berlin");
        assertThat(firstValue(cities)).isEqualTo(10.0);
    }

    @Test
    void bodoSeesHis() {
        Result cities = run(CITIES, CitiesUnderSeveralRolesCatalogSupplier.ROLE_BODO);

        assertThat(rowNames(cities)).containsExactly("Jena");
        assertThat(firstValue(cities)).isEqualTo(20.0);
    }

    /** Someone standing in for both is named for both, and sees both -- in either order. */
    @Test
    void namingBothRolesSeesBothCities() {
        assertThat(rowNames(run(CITIES, CitiesUnderSeveralRolesCatalogSupplier.ROLE_ANNA,
                CitiesUnderSeveralRolesCatalogSupplier.ROLE_BODO))).containsExactly("Berlin", "Jena");
        assertThat(rowNames(run(CITIES, CitiesUnderSeveralRolesCatalogSupplier.ROLE_BODO,
                CitiesUnderSeveralRolesCatalogSupplier.ROLE_ANNA))).containsExactly("Berlin", "Jena");
    }

    /** What the country shows each of them: the one city they may see, rolled up over it. */
    @Test
    void theCountryShowsEachPersonWhatTheyMaySee() {
        assertThat(firstValue(run(COUNTRY, CitiesUnderSeveralRolesCatalogSupplier.ROLE_ANNA))).isEqualTo(10.0);
        assertThat(firstValue(run(COUNTRY, CitiesUnderSeveralRolesCatalogSupplier.ROLE_BODO))).isEqualTo(20.0);
        assertThat(firstValue(run(COUNTRY, CitiesUnderSeveralRolesCatalogSupplier.ROLE_ANNA,
                CitiesUnderSeveralRolesCatalogSupplier.ROLE_BODO))).isEqualTo(30.0);
    }
}
