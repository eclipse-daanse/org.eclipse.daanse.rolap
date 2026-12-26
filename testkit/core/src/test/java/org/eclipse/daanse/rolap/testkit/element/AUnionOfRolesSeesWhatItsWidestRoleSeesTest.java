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
import static org.eclipse.daanse.rolap.testkit.element.TwoRolesOverOneHierarchyCatalogSupplier.ROLE_PART;
import static org.eclipse.daanse.rolap.testkit.element.TwoRolesOverOneHierarchyCatalogSupplier.ROLE_WIDE;

import java.util.List;

import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.AccessMember;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * A union of roles is as wide as its widest role, and the order the roles are named in says nothing.
 *
 * <p>Two roles over one hierarchy: wideDe sees DE whole, partDe sees DE with Jena locked away. Named
 * together they are one role, and a union takes the most generous answer any of its roles gives -- the
 * engine says so itself where it asks whether a member has descendants out of reach: "If any of the roles
 * return all the members, we assume that all descendants are accessible when we create a union of these
 * roles."
 *
 * <p>Three answers are asked of each order, because the value alone hides the difference: a member rolled
 * up over what a role may see still sums to the whole when the union may see the whole.
 *
 * <pre>
 *  Geo              Sold      wideDe         partDe              union, either order
 *  DE                 30        30, whole      10, Jena locked     30, whole
 *    Berlin           10        10             10                  10
 *    Jena             20        20             --                   20
 * </pre>
 */
class AUnionOfRolesSeesWhatItsWidestRoleSeesTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static Context<?> context;

    @BeforeAll
    static void start() throws Exception {
        ActiveDatabase db = DATABASES.activate("UnionOfRoles");
        TwoRolesOverOneHierarchyCatalogSupplier supplier = new TwoRolesOverOneHierarchyCatalogSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
        TwoRolesOverOneHierarchyCatalogSupplier.insertRows(db.dataSource());
        context = new TestContext(db.dataSource(), db.dialect(), supplier);
    }

    /** What a connection under these roles says about the country: its value, its access, its descendants. */
    private record Answer(Object sold, AccessMember access, boolean descendantsOutOfReach, List<String> children) {
    }

    private static Answer answerUnder(String... roles) {
        Connection connection = context.getConnection(new ConnectionProps(List.of(roles)));
        Result country = connection.execute(connection
                .parseQuery("SELECT {[Measures].[Sold]} ON 0, {[Geo].[Geo].[DE]} ON 1 FROM [Sales]"));
        // The member standing on the axis may be one a role worked out over what it may see; the cube's own
        // member is the one the role was asked about, and that is what it shows.
        Member de = country.getAxes()[1].getPositions().getFirst().getFirst().shows();
        Result cities = connection.execute(connection
                .parseQuery("SELECT {[Measures].[Sold]} ON 0, {[Geo].[Geo].[DE].Children} ON 1 FROM [Sales]"));
        return new Answer(country.getCell(new int[] { 0, 0 }).getValue(),
                connection.getRole().getAccess(de),
                connection.getRole().getAccessDetails(de.getHierarchy()).hasInaccessibleDescendants(de),
                cities.getAxes()[1].getPositions().stream().map(p -> p.getFirst().getName()).toList());
    }

    /** The order of two names is not information, so it must not change a single answer. */
    @Test
    void theSameRolesAnswerTheSameInEitherOrder() {
        assertThat(answerUnder(ROLE_PART, ROLE_WIDE)).isEqualTo(answerUnder(ROLE_WIDE, ROLE_PART));
    }

    @Test
    void theUnionAnswersAsItsWidestRoleDoes() {
        assertThat(answerUnder(ROLE_WIDE, ROLE_PART)).isEqualTo(answerUnder(ROLE_WIDE));
        assertThat(answerUnder(ROLE_PART, ROLE_WIDE)).isEqualTo(answerUnder(ROLE_WIDE));
    }

    /** The two roles on their own, so the fixture itself is pinned and the union has something to be wider than. */
    @Test
    void eachRoleOnItsOwnSeesWhatItWasGranted() {
        assertThat(answerUnder(ROLE_WIDE))
                .isEqualTo(new Answer(30.0, AccessMember.ALL, false, List.of("Berlin", "Jena")));
        assertThat(answerUnder(ROLE_PART))
                .isEqualTo(new Answer(10.0, AccessMember.CUSTOM, true, List.of("Berlin")));
    }
}
