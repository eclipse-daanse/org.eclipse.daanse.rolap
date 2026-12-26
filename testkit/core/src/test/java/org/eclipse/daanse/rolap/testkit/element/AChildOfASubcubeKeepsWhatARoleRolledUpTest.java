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
import java.util.Map;

import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.access.AccessMember;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.connection.ConnectionProps;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.query.component.Query;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import java.util.stream.IntStream;

/**
 * The children a subcube names, asked with the access each one carries, where a child is itself a member a
 * role rolled up.
 *
 * <p>Asked for the children of a member together with their access, a subcube maps each child to the
 * member the query may reach. Two members stand at the place of a rolled up child: the stand-in the role
 * worked out, and the member behind it. The stand-in is the fuller of the two -- it knows which of its own
 * children the role allows -- and it is the one whose consumer builds a SQL restriction from what it finds,
 * so that is the one the subcube has to keep.
 *
 * <p>With three levels and one district denied, both the country and one of its cities are rolled up, so a
 * child of the member asked about is a stand-in. Two levels cannot show this: there, only the top is ever
 * rolled up.
 */
class AChildOfASubcubeKeepsWhatARoleRolledUpTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static Connection connection;

    @BeforeAll
    static void start() throws Exception {
        ActiveDatabase db = DATABASES.activate("ThreeLevelsUnderARole");
        ThreeLevelsUnderARoleCatalogSupplier supplier = new ThreeLevelsUnderARoleCatalogSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
        ThreeLevelsUnderARoleCatalogSupplier.insertRows(db.dataSource());
        TestContext ctx = new TestContext(db.dataSource(), db.dialect(), supplier);
        connection = ((Context<?>) ctx)
                .getConnection(new ConnectionProps(List.of(ThreeLevelsUnderARoleCatalogSupplier.ROLE)));
    }

    private static Result run(String mdx) {
        return connection.execute(connection.parseQuery(mdx));
    }

    private static List<String> rowNames(Result result) {
        return result.getAxes()[1].getPositions().stream().map(p -> p.getFirst().getName()).toList();
    }

    private static List<Object> rowValues(Result result) {
        return IntStream.range(0, result.getAxes()[1].getPositions().size())
                .mapToObj(i -> result.getCell(new int[] { 0, i }).getValue()).toList();
    }

    /** The fixture itself: what the role rolls each of the three members up to. */
    @Test
    void theRoleRollsUpOverWhatItMaySee() {
        assertThat(rowValues(run("SELECT {[Measures].[Sold]} ON 0, "
                + "{[Geo].[Geo].[DE], [Geo].[Geo].[DE].[Berlin], [Geo].[Geo].[DE].[Jena]} ON 1 FROM [Sales]")))
                .containsExactly(15.0, 10.0, 5.0);
    }

    /** Without a subcube both children are there, the rolled up one with the value the role allows. */
    @Test
    void bothChildrenAreThereWithoutASubcube() {
        Result children = run("SELECT {[Measures].[Sold]} ON 0, {[Geo].[Geo].[DE].Children} ON 1 FROM [Sales]");

        assertThat(rowNames(children)).containsExactly("Berlin", "Jena");
        assertThat(rowValues(children)).containsExactly(10.0, 5.0);
    }

    /** A subcube over one of the cities leaves the other out, and keeps the value the role allows. */
    @Test
    void theSubcubeKeepsOnlyTheChildItNames() {
        Result children = run("SELECT {[Measures].[Sold]} ON 0, {[Geo].[Geo].[DE].Children} ON 1 "
                + "FROM (SELECT {[Geo].[Geo].[DE].[Berlin]} ON 0 FROM [Sales])");

        assertThat(rowNames(children)).containsExactly("Berlin");
        assertThat(rowValues(children)).containsExactly(10.0);
    }

    /**
     * The map a subcube answers with: one child, the access the role worked out, and the stand-in rather
     * than the member behind it.
     */
    @Test
    void theChildTheSubcubeAnswersWithIsTheStandIn() {
        Map<? extends Member, AccessMember> children = childrenOfGermanyUnder(
                "SELECT {[Measures].[Sold]} ON 0 FROM (SELECT {[Geo].[Geo].[DE].[Berlin]} ON 0 FROM [Sales])");

        assertThat(children).hasSize(1);
        Member child = children.keySet().iterator().next();
        assertThat(child.getName()).isEqualTo("Berlin");
        assertThat(children.get(child)).isEqualTo(AccessMember.CUSTOM);
        // The fuller of the two members standing at that place: it shows another, so it is the stand-in the
        // role worked out, not the cube's own member.
        assertThat(child.shows()).isNotSameAs(child);
    }

    /** Without a subcube nothing stands in front of the children, so the same question answers plainly. */
    @Test
    void withoutASubcubeTheChildrenAreTheCubesOwnMembers() {
        Map<? extends Member, AccessMember> children = childrenOfGermanyUnder(
                "SELECT {[Measures].[Sold]} ON 0 FROM [Sales]");

        assertThat(children).hasSize(2);
        // nothing stands in front: each child shows itself -- the same object in the ROLAP tree, the stored member behind
        // its role face in the bound tree (RuntimeLimitedMember, G3 V2), never a subcube's stand-in
        assertThat(children.keySet()).allSatisfy(child -> assertThat(child.shows().getUniqueName())
                .isEqualTo(child.getUniqueName()));
        assertThat(children.values()).containsExactlyInAnyOrder(AccessMember.CUSTOM, AccessMember.ALL);
    }

    /**
     * Asks a query's own reader for the children of Germany with their access. The subcube's maps are built
     * while the result is worked out, so the query runs before it knows what its subcube names.
     */
    private static Map<? extends Member, AccessMember> childrenOfGermanyUnder(String mdx) {
        Query query = connection.parseQuery(mdx);
        connection.execute(query);
        CatalogReader reader = query.getCatalogReader(true);
        Member germany = run("SELECT {[Measures].[Sold]} ON 0, {[Geo].[Geo].[DE]} ON 1 FROM [Sales]").getAxes()[1]
                .getPositions().getFirst().getFirst();
        return reader.getMemberChildrenWithDetails(germany, null);
    }
}
