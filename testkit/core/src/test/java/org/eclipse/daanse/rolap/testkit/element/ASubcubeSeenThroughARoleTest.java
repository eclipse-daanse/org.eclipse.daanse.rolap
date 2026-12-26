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
import org.eclipse.daanse.olap.api.result.Position;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * A query over a subcube, asked by a role that sees part of what the subcube names.
 *
 * <p>Both things put a stand-in in front of a member: a subcube names the members a query may reach, and a
 * role rolls a member up over the children it may see. Where they meet, the query has to follow what the
 * stand-in shows -- the member itself -- or it looks up the children of something the catalog never had.
 *
 * <pre>
 *  Geo              Sold      the role sees
 *  DE                 30        DE, rolled up over what it may see  -> 10
 *    Berlin           10          Berlin
 *    Jena             20          -- locked away
 *  FR                  5        -- no grant
 * </pre>
 */
class ASubcubeSeenThroughARoleTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static Connection connection;

    @BeforeAll
    static void start() throws Exception {
        ActiveDatabase db = DATABASES.activate("SubcubeUnderARole");
        SubcubeUnderARoleCatalogSupplier supplier = new SubcubeUnderARoleCatalogSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
        SubcubeUnderARoleCatalogSupplier.insertRows(db.dataSource());
        TestContext ctx = new TestContext(db.dataSource(), db.dialect(), supplier);
        connection = ((Context<?>) ctx)
                .getConnection(new ConnectionProps(List.of(SubcubeUnderARoleCatalogSupplier.ROLE)));
    }

    private static Result run(String mdx) {
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> rowNames(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.getFirst().getName()).toList();
    }

    @Test
    void theCountryTheSubcubeNamesShowsWhatTheRoleMaySee() {
        Result result = run("SELECT {[Measures].[Sold]} ON 0, [Geo].[Geo].[Country].Members ON 1 "
                + "FROM (SELECT {[Geo].[Geo].[DE]} ON 0 FROM [Sales])");

        assertThat(rowNames(result)).containsExactly("DE");
        assertThat(result.getCell(new int[] { 0, 0 }).getValue()).isEqualTo(10.0);
    }

    /** The children of a member the role rolled up, asked through the subcube. */
    @Test
    void theChildrenOfThatCountryAreTheOnesTheRoleMaySee() {
        Result result = run("SELECT {[Measures].[Sold]} ON 0, [Geo].[Geo].[DE].Children ON 1 "
                + "FROM (SELECT {[Geo].[Geo].[DE]} ON 0 FROM [Sales])");

        assertThat(rowNames(result)).containsExactly("Berlin");
        assertThat(result.getCell(new int[] { 0, 0 }).getValue()).isEqualTo(10.0);
    }

    /** What the subcube leaves out stays out, whatever the role would allow. */
    @Test
    void theCountryTheSubcubeLeavesOutIsNotThere() {
        Result result = run("SELECT {[Measures].[Sold]} ON 0, [Geo].[Geo].[Country].Members ON 1 "
                + "FROM (SELECT {[Geo].[Geo].[DE]} ON 0 FROM [Sales])");

        assertThat(rowNames(result)).doesNotContain("FR");
    }

    @Test
    void positionsCarryTheMemberTheStandInShows() {
        Result result = run("SELECT {[Measures].[Sold]} ON 0, [Geo].[Geo].[Country].Members ON 1 "
                + "FROM (SELECT {[Geo].[Geo].[DE]} ON 0 FROM [Sales])");

        Position position = result.getAxes()[1].getPositions().getFirst();
        assertThat(position.getFirst().shows().getName()).isEqualTo("DE");
        assertThat(position.getFirst().getUniqueName()).isEqualTo("[Geo].[Geo].[DE]");
    }
}
