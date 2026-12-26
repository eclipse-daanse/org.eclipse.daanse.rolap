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
 * A set in the slicer, and a member above that set named in an expression, under a role that denies one city
 * -- on the relational art.
 *
 * <p>Two things stand in front of a member here at once: the set in the slicer puts a stand-in for what the
 * slicer holds, and the role puts one for what it rolls up. An expression naming the country has to read the
 * role's answer, not the slicer's: the country is not part of the set, so the set does not restrict it, while
 * the role does.
 */
class ASetSlicerMeetsAnAncestorNamedInAnExpressionTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static TestContext context;

    @BeforeAll
    static void start() throws Exception {
        ActiveDatabase db = DATABASES.activate("CitiesUnderSeveralRolesSlicer");
        CitiesUnderSeveralRolesCatalogSupplier supplier = new CitiesUnderSeveralRolesCatalogSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
        CitiesUnderSeveralRolesCatalogSupplier.insertRows(db.dataSource());
        context = new TestContext(db.dataSource(), db.dialect(), supplier);
    }

    private static final String SLICER =
            " FROM [Sales] WHERE {[Geo].[Geo].[DE].[Berlin], [Geo].[Geo].[DE].[Kiel]}";

    private static Object valueOf(String mdx, String... roles) {
        Connection connection = ((Context<?>) context).getConnection(new ConnectionProps(List.of(roles)));
        Result result = connection.execute(connection.parseQuery(mdx));
        return result.getCell(new int[] { 0 }).getValue();
    }

    /** The slicer alone: the two cities it holds, both of which the role may see. */
    @Test
    void theSetInTheSlicerSumsTheCitiesItHolds() {
        assertThat(valueOf("SELECT {[Measures].[Sold]} ON 0" + SLICER,
                CitiesUnderSeveralRolesCatalogSupplier.ROLE_PARTIAL)).isEqualTo(15.0);
    }

    /** The country named in an expression: what the role may see of it, not what the slicer holds. */
    @Test
    void theCountryNamedInAnExpressionIsWhatTheRoleMaySeeOfIt() {
        assertThat(valueOf("WITH MEMBER [Measures].[DeSold] AS '([Measures].[Sold], [Geo].[Geo].[DE])' "
                + "SELECT {[Measures].[DeSold]} ON 0" + SLICER,
                CitiesUnderSeveralRolesCatalogSupplier.ROLE_PARTIAL)).isEqualTo(22.0);
    }

    /**
     * Under a role that restricts nothing the same expression reads the whole country, denied city and all.
     * A connection on this art has to name a role, so the baseline is a role that grants the hierarchy
     * whole rather than no role at all.
     */
    @Test
    void underARoleThatRestrictsNothingItIsTheWholeCountry() {
        assertThat(valueOf("WITH MEMBER [Measures].[DeSold] AS '([Measures].[Sold], [Geo].[Geo].[DE])' "
                + "SELECT {[Measures].[DeSold]} ON 0" + SLICER,
                CitiesUnderSeveralRolesCatalogSupplier.ROLE_WHOLE)).isEqualTo(42.0);
    }

    /** A city of the set named in an expression stands for itself, not for the set. */
    @Test
    void aCityOfTheSetNamedInAnExpressionStandsForItself() {
        assertThat(valueOf("WITH MEMBER [Measures].[BerlinSold] AS "
                + "'([Measures].[Sold], [Geo].[Geo].[DE].[Berlin])' SELECT {[Measures].[BerlinSold]} ON 0"
                + SLICER, CitiesUnderSeveralRolesCatalogSupplier.ROLE_PARTIAL)).isEqualTo(10.0);
    }
}
