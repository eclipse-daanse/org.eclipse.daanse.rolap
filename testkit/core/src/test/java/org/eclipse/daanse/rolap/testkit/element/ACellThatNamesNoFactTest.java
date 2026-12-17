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

import java.util.Map;

import org.eclipse.daanse.jdbc.datasource.testkit.api.ActiveDatabase;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.result.DrillThroughCubeChoice;
import org.eclipse.daanse.cwm.testkit.database.DatabaseLayer;
import org.eclipse.daanse.rolap.testkit.core.TestContext;
import org.eclipse.daanse.rolap.testkit.core.TestDatabases;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * A cell whose measure names no facts -- a constant, worked out without reading anything -- and what a
 * drill-through may show for it.
 *
 * <p>In a cube of its own the answer is that cube: the measure does not narrow the facts, so the other
 * coordinates alone say which rows are meant. A cube drawing on two sets of facts has no such answer, and
 * says so instead of picking one; a cube drawing twice on the <em>same</em> set has one and gives it. A
 * catalog that wants the answer the older line gave says
 * {@code drillThroughOnAmbiguousVirtualCube=FIRST_FACT_SET}.
 *
 * <pre>
 *  Sales      over SALES      Sold          Net   draws on Sales and Returns   -- two sets
 *  Returns    over RETURNS    Returned      Twice draws on Sales and SalesAgain -- one set, twice
 *  SalesAgain over SALES      SoldAgain
 * </pre>
 */
class ACellThatNamesNoFactTest {

    /** The databases this class activates, given back after their test method or the class. */
    @RegisterExtension
    static final TestDatabases DATABASES = new TestDatabases();

    private static TwoFactSetsCatalogSupplier supplier;
    private static ActiveDatabase db;

    @BeforeAll
    static void start() throws Exception {
        db = DATABASES.activate("TwoFactSetsCatalog");
        supplier = new TwoFactSetsCatalogSupplier();
        DatabaseLayer.apply(db.dataSource(), db.dialect(), supplier.schema());
        TwoFactSetsCatalogSupplier.insertRows(db.dataSource());
    }

    private static boolean drillableConstantIn(String cube, Map<String, Object> config) {
        TestContext ctx = new TestContext(db.dataSource(), db.dialect(), supplier);
        config.forEach(ctx::putConfigValue);
        Connection connection = ctx.getConnectionWithDefaultRole();
        Result result = connection.execute(connection.parseQuery(
                "WITH MEMBER [Measures].[Five] AS 5 SELECT {[Measures].[Five]} ON 0 FROM [" + cube + "]"));
        return result.getCell(new int[] { 0 }).canDrillThrough();
    }

    @Test
    void aCellOfACubeOfItsOwnIsDrillableBecauseTheOtherCoordinatesSayWhichRows() {
        assertThat(drillableConstantIn("Sales", Map.of())).isTrue();
    }

    @Test
    void aCellOfACubeDrawingOnTwoSetsOfFactsIsNotDrillable() {
        assertThat(drillableConstantIn("Net", Map.of())).isFalse();
    }

    @Test
    void aCubeDrawingTwiceOnOneSetOfFactsAnswersIt() {
        assertThat(drillableConstantIn("Twice", Map.of())).isTrue();
    }

    @Test
    void theAnswerOfTheOlderLineCanBeAskedFor() {
        assertThat(drillableConstantIn("Net", Map.of("drillThroughOnAmbiguousVirtualCube", "FIRST_FACT_SET")))
                .isTrue();
    }

    /**
     * What the warning at load is derived from: how many sets of facts a cube draws on. Two cubes over one
     * table count once, which is why the cube drawing twice on the same set has an answer at all.
     */
    @Test
    void aCubeSaysHowManySetsOfFactsItDrawsOn() {
        TestContext ctx = new TestContext(db.dataSource(), db.dialect(), supplier);
        Connection connection = ctx.getConnectionWithDefaultRole();

        assertThat(DrillThroughCubeChoice.factSetsOf(cubeNamed(connection, "Net"))).hasSize(2);
        assertThat(DrillThroughCubeChoice.factSetsOf(cubeNamed(connection, "Twice"))).hasSize(1);
    }

    private static Cube cubeNamed(Connection connection, String name) {
        return connection.getCatalog().getCubes().stream().filter(c -> name.equals(c.getName())).findFirst()
                .orElseThrow();
    }

    /** A stored measure names its own facts, whatever the cube it is shown in. */
    @Test
    void aStoredMeasureOfACubeDrawingOnTwoStaysDrillable() {
        TestContext ctx = new TestContext(db.dataSource(), db.dialect(), supplier);
        Connection connection = ctx.getConnectionWithDefaultRole();
        Result result = connection
                .execute(connection.parseQuery("SELECT {[Measures].[Sold]} ON 0 FROM [Net]"));

        assertThat(result.getCell(new int[] { 0 }).getValue()).isEqualTo(10.0);
        assertThat(result.getCell(new int[] { 0 }).canDrillThrough()).isTrue();
    }
}
