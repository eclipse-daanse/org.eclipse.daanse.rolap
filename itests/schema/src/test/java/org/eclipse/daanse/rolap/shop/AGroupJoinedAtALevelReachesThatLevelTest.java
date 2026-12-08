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
 * Facts joined to a dimension at a level above its lowest reach that level and no deeper: the goals are set per
 * year, so their granularity in the order date is the year; facts joined at the lowest level name none.
 */
@RolapContextTest(value = ShopCatalog.class, dbScope = DbScope.PER_CLASS)
class AGroupJoinedAtALevelReachesThatLevelTest {

    @Test
    void theGoalsReachTheYear(Connection connection) {
        Cube shop = Shop.cube(connection, ShopCatalog.CUBE);

        assertThat(Shop.measure(shop, "Goal").granularityIn(Shop.dimension(shop, "Ordered")))
                .map(level -> level.getName()).contains("Year");
    }

    @Test
    void theSalesNameNoLevel(Connection connection) {
        Cube shop = Shop.cube(connection, ShopCatalog.CUBE);

        assertThat(Shop.measure(shop, "Revenue").granularityIn(Shop.dimension(shop, "Ordered"))).isEmpty();
    }
}
