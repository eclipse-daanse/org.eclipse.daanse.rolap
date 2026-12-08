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
package org.eclipse.daanse.rolap.shop;

import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A stored measure belongs to the measure group of the cube whose facts it reads, as the memory way declares the
 * groups of the same shop: in the joined cube each measure names the cube it comes from.
 */
@RolapContextTest(value = ShopCatalog.class, dbScope = DbScope.PER_CLASS)
class AMeasureBelongsToTheGroupOfItsFactsTest {

    @Test
    void eachMeasureNamesTheCubeOfItsFacts(Connection connection) {
        Cube shop = Shop.cube(connection, ShopCatalog.CUBE);

        assertThat(Shop.measure(shop, "Revenue").measureGroup()).contains("Sales");
        assertThat(Shop.measure(shop, "Goal").measureGroup()).contains("Goal");
        assertThat(Shop.measure(shop, "Units").measureGroup()).contains("Stock");
        assertThat(Shop.measure(shop, "Budget").measureGroup()).contains("Budget");
    }

    @Test
    void aMeasureOfACubeOfItsOwnNamesThatCube(Connection connection) {
        Cube sales = Shop.cube(connection, "Sales");

        assertThat(Shop.measure(sales, "Revenue").measureGroup()).contains("Sales");
    }
}
