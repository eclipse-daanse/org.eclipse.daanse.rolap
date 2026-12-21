/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2015-2017 Hitachi Vantara and others
 * All Rights Reserved.
 *
 * ---- All changes after Fork in 2023 ------------------------
 *
 * Project: Eclipse daanse
 *
 * Copyright (c) 2023 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors after Fork in 2023:
 *   SmartCity Jena - initial
 */
package org.eclipse.daanse.rolap;

import static org.eclipse.daanse.rolap.testkit.assertions.MdxAssert.assertThatQuery;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.CUSTOM_COUNT_MEASURE_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.CUSTOM_COUNT_MEASURE_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_HIDDEN_WHEN_NON_EMPTY_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_HIDDEN_WHEN_NON_EMPTY_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_SHOWN_COUNTRIES_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_SHOWN_COUNTRIES_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_SHOWN_NOT_MORE_THAN_EXIST_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_SHOWN_NOT_MORE_THAN_EXIST_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_SHOWN_STATES_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.EMPTY_CELLS_ARE_SHOWN_STATES_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.IMPLICIT_COUNT_MEASURE_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.IMPLICIT_COUNT_MEASURE_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.NON_EMPTY_IS_NOT_IGNORED_WHEN_TWO_PARAMS_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.NON_EMPTY_IS_NOT_IGNORED_WHEN_TWO_PARAMS_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.RESULTS_ARE_SHOWN_NOT_MORE_THAN_EXIST_2_PARAMS_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.RESULTS_ARE_SHOWN_NOT_MORE_THAN_EXIST_2_PARAMS_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.ROLE_RESTRICTION_WORKS_DF_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.ROLE_RESTRICTION_WORKS_DF_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.ROLE_RESTRICTION_WORKS_DF_ROLE_NAME;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.ROLE_RESTRICTION_WORKS_WA_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.ROLE_RESTRICTION_WORKS_WA_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.ROLE_RESTRICTION_WORKS_WA_ROLE_NAME;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.SUM_MEASURE_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.SUM_MEASURE_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_CITIES_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_CITIES_RESULT;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_STATES_QUERY;
import static org.eclipse.daanse.rolap.RolapNativeTopCountTestCases.TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_STATES_RESULT;

import java.util.List;

import org.assertj.core.api.Assertions;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.CatalogSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartDatabaseSupplier;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.eclipse.daanse.rolap.testkit.junit.api.Roles;
import org.junit.jupiter.api.Test;
import org.eclipse.daanse.test.FoodmartData;

/**
 * @author Andrey Khayrutdinov
 * @see RolapNativeTopCountTestCases
 */
@RolapContextTest(FoodmartTestInstance.class)
class RolapNativeTopCountTest extends BatchTestCase {

    /**
     * A slicer member that aggregates a set holding a member twice counts it twice, as Analysis Services does 
     * (Aggregate({Boats, Garden, Boats}) is their Sum):
     * the native TopCount, which reads the set as a predicate and so counts it once, declines, and the cities follow
     * the doubled Store Sqft -- Spokane and Los Angeles, not Tacoma and Merida.
     */
    @Test
    void aSlicerAggregatingAMemberTwiceCountsItTwice(Connection connection) {
        Result result = connection.execute(connection.parseQuery("WITH MEMBER"
                + " [Store Type].[Store Type].[C2] AS Aggregate({[Store Type].[Store Type].[Supermarket],"
                + " [Store Type].[Store Type].[Deluxe Supermarket], [Store Type].[Store Type].[Supermarket]})"
                + " SELECT TopCount([Store].[Store].[Store City].Members, 4, [Measures].[Store Sqft]) ON COLUMNS"
                + " FROM [Store] WHERE ([Store Type].[Store Type].[C2])"));
        List<String> cities = result.getAxes()[0].getPositions().stream()
                .map(position -> position.get(0).getName()).toList();
        Assertions.assertThat(cities).containsExactly("Bremerton", "Orizaba", "Spokane",
                "Los Angeles");
        Assertions.assertThat(((Number) result.getCell(new int[] { 2 }).getValue()).doubleValue())
                .as("Spokane, a supermarket counted twice").isEqualTo(60536.0);
    }

    @Test
    void testTopCount_ImplicitCountMeasure(Connection connection) throws Exception {
        assertThatQuery(connection,
            IMPLICIT_COUNT_MEASURE_QUERY).returnsGrid(IMPLICIT_COUNT_MEASURE_RESULT);
    }

    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, SchemaModifiersEmf.CustomCountMeasureCubeName.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    void testTopCount_CountMeasure(Connection connection) throws Exception {
        assertThatQuery(connection,
            CUSTOM_COUNT_MEASURE_QUERY).returnsGrid(CUSTOM_COUNT_MEASURE_RESULT);
    }

    @Test
    void testTopCount_SumMeasure(Connection connection) throws Exception {
        assertThatQuery(connection, SUM_MEASURE_QUERY).returnsGrid(SUM_MEASURE_RESULT);
    }

    @Test
    void testEmptyCellsAreShown_Countries(Connection connection) {
        assertThatQuery(connection,
            EMPTY_CELLS_ARE_SHOWN_COUNTRIES_QUERY).returnsGrid(
            EMPTY_CELLS_ARE_SHOWN_COUNTRIES_RESULT);
    }

    @Test
    void testEmptyCellsAreShown_States(Connection connection) {
        assertThatQuery(connection,
            EMPTY_CELLS_ARE_SHOWN_STATES_QUERY).returnsGrid(
            EMPTY_CELLS_ARE_SHOWN_STATES_RESULT);
    }

    @Test
    void testEmptyCellsAreShown_ButNoMoreThanReallyExist(Connection connection) {
        assertThatQuery(connection,
            EMPTY_CELLS_ARE_SHOWN_NOT_MORE_THAN_EXIST_QUERY).returnsGrid(
            EMPTY_CELLS_ARE_SHOWN_NOT_MORE_THAN_EXIST_RESULT);
    }

    @Test
    void testEmptyCellsAreHidden_WhenNonEmptyIsDeclaredExplicitly(Connection connection) {
        assertThatQuery(connection,
            EMPTY_CELLS_ARE_HIDDEN_WHEN_NON_EMPTY_QUERY).returnsGrid(
            EMPTY_CELLS_ARE_HIDDEN_WHEN_NON_EMPTY_RESULT);
    }


    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, SchemaModifiersEmf.RoleRestrictionWorksWaRoleDef.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    void testRoleRestrictionWorks_ForRowWithData(
        @Roles(ROLE_RESTRICTION_WORKS_WA_ROLE_NAME) Connection connection) throws Exception
    {
        assertThatQuery(connection,
            ROLE_RESTRICTION_WORKS_WA_QUERY).returnsGrid(
            ROLE_RESTRICTION_WORKS_WA_RESULT);
    }

    @Test
    @RolapContextTest(catalog = { CatalogSupplier.class, SchemaModifiersEmf.RoleRestrictionWorksDfRoleDef.class },
            database = FoodmartDatabaseSupplier.class, data = FoodmartData.class)
    void testRoleRestrictionWorks_ForRowWithOutData(
        @Roles(ROLE_RESTRICTION_WORKS_DF_ROLE_NAME) Connection connection) throws Exception
    {
        assertThatQuery(connection,
            ROLE_RESTRICTION_WORKS_DF_QUERY).returnsGrid(
            ROLE_RESTRICTION_WORKS_DF_RESULT);
    }

    @Test
    void testMimicsHeadWhenTwoParams_States(Connection connection) {
        assertThatQuery(connection,
            TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_STATES_QUERY).returnsGrid(
            TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_STATES_RESULT);
    }

    @Test
    void testMimicsHeadWhenTwoParams_Cities(Connection connection) {
        assertThatQuery(connection,
            TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_CITIES_QUERY).returnsGrid(
            TOPCOUNT_MIMICS_HEAD_WHEN_TWO_PARAMS_CITIES_RESULT);
    }

    @Test
    void testMimicsHeadWhenTwoParams_ShowsNotMoreThanExist(Connection connection) {
        assertThatQuery(connection,
            RESULTS_ARE_SHOWN_NOT_MORE_THAN_EXIST_2_PARAMS_QUERY).returnsGrid(
            RESULTS_ARE_SHOWN_NOT_MORE_THAN_EXIST_2_PARAMS_RESULT);
    }

    @Test
    void testMimicsHeadWhenTwoParams_DoesNotIgnoreNonEmpty(Connection connection) {
        assertThatQuery(connection,
            NON_EMPTY_IS_NOT_IGNORED_WHEN_TWO_PARAMS_QUERY).returnsGrid(
            NON_EMPTY_IS_NOT_IGNORED_WHEN_TWO_PARAMS_RESULT);
    }

    /** Named bridge onto the FoodMart CSVs (for the {@code data =} supplier form). */
}
