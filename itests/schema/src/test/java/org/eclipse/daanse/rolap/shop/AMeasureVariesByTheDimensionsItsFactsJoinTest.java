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
import org.eclipse.daanse.olap.api.element.Measure;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A measure varies by the dimensions the cube of its facts joins and by no other dimension of the joined cube: the
 * stock knows no dates, the goals know no payment date, version or currency.
 */
@RolapContextTest(value = ShopCatalog.class, dbScope = DbScope.PER_CLASS)
class AMeasureVariesByTheDimensionsItsFactsJoinTest {

    @Test
    void theStockVariesByProductAndStoreOnly(Connection connection) {
        Cube shop = Shop.cube(connection, ShopCatalog.CUBE);
        Measure units = Shop.measure(shop, "Units");

        assertThat(units.varies(Shop.dimension(shop, "Product"))).as("Product").isTrue();
        assertThat(units.varies(Shop.dimension(shop, "Store"))).as("Store").isTrue();
        assertThat(units.varies(Shop.dimension(shop, "Ordered"))).as("Ordered").isFalse();
        assertThat(units.varies(Shop.dimension(shop, "Version"))).as("Version").isFalse();
    }

    @Test
    void theGoalsVaryByTheOrderDateAndTheStore(Connection connection) {
        Cube shop = Shop.cube(connection, ShopCatalog.CUBE);
        Measure goal = Shop.measure(shop, "Goal");

        assertThat(goal.varies(Shop.dimension(shop, "Ordered"))).as("Ordered").isTrue();
        assertThat(goal.varies(Shop.dimension(shop, "Paid"))).as("Paid").isFalse();
        assertThat(goal.varies(Shop.dimension(shop, "Currency"))).as("Currency").isFalse();
    }
}
