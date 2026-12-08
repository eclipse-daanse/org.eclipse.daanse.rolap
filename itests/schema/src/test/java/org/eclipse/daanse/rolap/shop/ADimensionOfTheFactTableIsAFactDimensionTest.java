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
 * A dimension whose members are read from the fact table itself, without a table of its own, is a fact dimension;
 * a dimension of its own table is not.
 */
@RolapContextTest(value = ShopCatalog.class, dbScope = DbScope.PER_CLASS)
class ADimensionOfTheFactTableIsAFactDimensionTest {

    @Test
    void theOrderLinesAreTheFacts(Connection connection) {
        Cube lines = Shop.cube(connection, "Lines");

        assertThat(Shop.dimension(lines, "Line").isFactDimension()).isTrue();
    }

    @Test
    void theStoresAreNot(Connection connection) {
        Cube lines = Shop.cube(connection, "Lines");

        assertThat(Shop.dimension(lines, "Store").isFactDimension()).isFalse();
        assertThat(Shop.dimension(lines, "Measures").isFactDimension()).as("the measures").isFalse();
    }
}
