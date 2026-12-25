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
package org.eclipse.daanse.rolap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;

/**
 * A cell rolled up in memory from cached segments that list the values of a column they aggregate away must have
 * every row of the column, the rows with NULL among them. FoodMart's stores have twenty distinct sqft values and
 * three USA stores (22, 23, 24) without one; two segments over USA that list the nine smaller and the eleven larger
 * sqft values together name every value but NULL. The USA total of a promotion rolled up from them lacked the three
 * stores' sales: Store Cost of No Promotion 141,758.58 instead of 165,214.85, the value the engine reads without the
 * cache (found it after ten thousand statements on one cache).
 *
 * <p>The promotions are a range of 39 of the 51, not the whole level: the loader drops the widest list predicate
 * first and stops once the cells it reads are below half of all, so the sqft lists stay lists in the segments;
 * under all 51 promotions the eleven larger values would be read as the whole column and the rollup would be right.
 */
@RolapContextTest(FoodmartTestInstance.class)
class ARollupOverListedValuesKeepsTheRowsWithNullTest {

    private static Result run(Context<?> context, String mdx) {
        Connection connection = context.getConnectionWithDefaultRole();
        try {
            return connection.execute(connection.parseQuery(mdx));
        } finally {
            connection.close();
        }
    }

    private static String sqftRange(String from, String to) {
        return "SELECT {[Measures].[Store Cost]} ON 0, {[Store Size in SQFT].[Store Size in SQFT].[" + from + "]"
                + " : [Store Size in SQFT].[Store Size in SQFT].[" + to + "]}"
                + " * {[Promotions].[Promotions].[Big Time Savings] : [Promotions].[Promotions].[Shelf Emptiers]} ON 1"
                + " FROM [Sales] WHERE [Store].[Store].[USA]";
    }

    @Test
    void theCountryTotalRolledUpFromTwoSqftListsKeepsTheStoresWithoutSqft(Context<?> context) {
        run(context, sqftRange("20319", "24597"));
        run(context, sqftRange("27694", "39696"));
        Result result = run(context, "SELECT {[Measures].[Store Cost]} ON 0, {[Promotions].[Promotions].[No Promotion]} ON 1"
                + " FROM [Sales] WHERE [Store].[Store].[USA]");
        assertEquals(165214.85, ((Number) result.getCell(new int[] { 0, 0 }).getValue()).doubleValue(), 0.01);
    }
}
