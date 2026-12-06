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
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.testkit.assertions.Mdx;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.rolap.testkit.junit.api.DbScope;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * The members a WHERE member determines on the slicer, the SQL way: the same members the memory way determines for
 * the same shop, each case a test of its own there.
 */
@RolapContextTest(value = ShopCatalog.class, dbScope = DbScope.PER_CLASS)
class TheSlicerDeterminesAsTheMemoryWayTest {

    private static final String REVENUE = "SELECT {[Measures].[Revenue]} ON 0 FROM [Shop] WHERE ";

    @Test
    void aCityDeterminesItsCountryAndItsPlaceInTheGeography(Connection connection) {
        Result result = Mdx.executeQuery(connection, REVENUE + "[Store].[City].[Jena]");

        assertThat(Shop.slicerMember(result, "[Store].[Country]")).isEqualTo("[Store].[Country].[Germany]");
        assertThat(Shop.slicerMember(result, "[Store].[Geography]")).isEqualTo("[Store].[Geography].[Germany].[Jena]");
        assertThat(Shop.slicerMember(result, "[Store].[Format]")).isEqualTo("[Store].[Format].[All Formats]");
    }

    @Test
    void aMonthDeterminesItsYear(Connection connection) {
        Result result = Mdx.executeQuery(connection, REVENUE + "[Ordered].[Calendar].[2025].[2025-07]");

        assertThat(Shop.slicerMember(result, "[Ordered].[Year]")).isEqualTo("[Ordered].[Year].[2025]");
    }

    @Test
    void aHiddenCodeDeterminesItsWholeChain(Connection connection) {
        Result result = Mdx.executeQuery(connection, REVENUE + "[Product].[Code].[G-300]");

        assertThat(Shop.slicerMember(result, "[Product].[Range]")).isEqualTo("[Product].[Range].[Bikes].[Gravel].[G-300]");
        assertThat(Shop.slicerMember(result, "[Product].[Subcategory]")).isEqualTo("[Product].[Subcategory].[Gravel]");
        assertThat(Shop.slicerMember(result, "[Product].[Category]")).isEqualTo("[Product].[Category].[Bikes]");
    }

    @Test
    void aCountryDeterminesNoCity(Connection connection) {
        Result result = Mdx.executeQuery(connection, REVENUE + "[Store].[Country].[Germany]");

        assertThat(Shop.slicerMember(result, "[Store].[City]")).isEqualTo("[Store].[City].[All Cities]");
        assertThat(Shop.slicerMember(result, "[Store].[Geography]")).isEqualTo("[Store].[Geography].[Germany]");
    }

    @Test
    void aYearOfTheOrderDateDeterminesNothingOfThePaymentDate(Connection connection) {
        Result result = Mdx.executeQuery(connection, REVENUE + "[Ordered].[Year].[2024]");

        assertThat(Shop.slicerMember(result, "[Ordered].[Calendar]")).isEqualTo("[Ordered].[Calendar].[2024]");
        assertThat(Shop.slicerMember(result, "[Paid].[Calendar]")).isEqualTo("[Paid].[Calendar].[All Periods]");
    }

    @Test
    void aCalculatedMemberDeterminesNothing(Connection connection) {
        Result result = Mdx.executeQuery(connection, "WITH MEMBER [Store].[City].[East] AS "
                + "Aggregate({[Store].[City].[Berlin], [Store].[City].[Jena]}) " + REVENUE + "[Store].[City].[East]");

        assertThat(Shop.slicerMember(result, "[Store].[Country]")).isEqualTo("[Store].[Country].[All Countries]");
    }

    @Test
    void aHierarchyWithoutAllStandsAtItsDefault(Connection connection) {
        Result result = Mdx.executeQuery(connection, REVENUE + "[Store].[City].[Jena]");

        assertThat(Shop.slicerMember(result, "[Version].[Version]")).isEqualTo("[Version].[Version].[Actual]");
        assertThat(Shop.slicerMember(result, "[Currency].[Currency]")).isEqualTo("[Currency].[Currency].[EUR]");
    }
}
