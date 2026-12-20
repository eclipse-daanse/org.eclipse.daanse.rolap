/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (c) 2002-2021 Hitachi Vantara.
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

import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.rolap.common.agg.CompoundPredicateInfo;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.rolap.common.result.RolapResult;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@RolapContextTest(FoodmartTestInstance.class)
class RolapEvaluatorTest {

    /** The slicer predicate's canonical wire text with identifier quoting stripped —
     *  the structural pin stays (columns, tuples, values, operators); the wire form is
     *  dialect-free by construction. */
    private static String unquoted(CompoundPredicateInfo info) {
        return info.getWirePredicate().canonical().replaceAll("[`\"\\[\\]]", "");
    }

    @Test
    void testGetSlicerPredicateInfo(Context<?> context) throws Exception {
        RolapResult result = (RolapResult) executeQuery(context.getConnectionWithDefaultRole(),
            "select  from sales "
            + "WHERE {[Time].[1997].Q1, [Time].[1997].Q2} "
            + "* { Store.[USA].[CA], Store.[USA].[WA]}");
        EvaluatorImpl evalulator = (EvaluatorImpl) result.getRootEvaluator();
        final CompoundPredicateInfo slicerPredicateInfo =
            slicerPredicate(evalulator);
        // SEMANTIC pin (the compound STRUCTURE legitimately differs per dialect: tuple-IN on
        // multi-value-IN dialects, OR-expansion elsewhere): every constrained column and every
        // slicer value must appear; satisfiability must hold.
        String p1 = unquoted(slicerPredicateInfo);
        for (String required : new String[] {"store.store_state", "time_by_day.the_year",
                "time_by_day.quarter", "CA", "WA", "1997", "Q1", "Q2"}) {
            Assertions.assertTrue(p1.contains(required),
                "missing " + required + " in: " + p1);
        }
        assertTrue(slicerPredicateInfo.isSatisfiable());
    }

    /*
    void testSlicerPredicateUnsatisfiable() {
        assertThatQuery(
            "select measures.[Customer Count] on 0 from [warehouse and sales] "
            + "WHERE {[Time].[1997].Q1, [Time].[1997].Q2} "
            + "*{[Warehouse].[USA].[CA], Warehouse.[USA].[WA]}", "");
        RolapResult result = (RolapResult) executeQuery(
            "select  from [warehouse and sales] "
            + "WHERE {[Time].[1997].Q1, [Time].[1997].Q2} "
            + "* Head([Warehouse].[Country].members, 2)");
        EvaluatorImpl evalulator = (EvaluatorImpl) result.getRootEvaluator();
        assertFalse(slicerPredicate(evalulator).isSatisfiable());
        assertNull(slicerPredicate(evalulator).getPredicate());
    }
    */

    @Test
    void testListColumnPredicateInfo(Context<?> context) throws Exception {
      RolapResult result = (RolapResult) executeQuery(context.getConnectionWithDefaultRole(),
          "select  from sales "
          + "WHERE {[Product].[Drink],[Product].[Non-Consumable]} ");
      EvaluatorImpl evalulator = (EvaluatorImpl) result.getRootEvaluator();
      final CompoundPredicateInfo slicerPredicateInfo =
          slicerPredicate(evalulator);
      assertEquals(
          "product_class.product_family in (Drink,Non-Consumable)",
          unquoted(slicerPredicateInfo));
      assertTrue(slicerPredicateInfo.isSatisfiable());
    }

    @Test
    void testOrPredicateInfo(Context<?> context) throws Exception {
      RolapResult result = (RolapResult) executeQuery(context.getConnectionWithDefaultRole(),
          "select  from sales "
          + "WHERE {[Product].[Drink].[Beverages],[Product].[Food].[Produce],[Product].[Non-Consumable]} ");
      EvaluatorImpl evalulator = (EvaluatorImpl) result.getRootEvaluator();
      final CompoundPredicateInfo slicerPredicateInfo =
          slicerPredicate(evalulator);
      // SEMANTIC pin — see testGetSlicerPredicateInfo.
      String p3 = unquoted(slicerPredicateInfo);
      for (String required : new String[] {"product_class.product_family",
              "product_class.product_department", "Drink", "Beverages", "Food",
              "Produce", "Non-Consumable"}) {
          Assertions.assertTrue(p3.contains(required),
              "missing " + required + " in: " + p3);
      }
      assertTrue(slicerPredicateInfo.isSatisfiable());
    }


    /**
     * The compound predicate of the evaluator's slicer, as the cell source makes it from the slicer's tuples and the
     * measure: the evaluator no longer keeps one of its own.
     */
    private static CompoundPredicateInfo slicerPredicate(EvaluatorImpl evaluator) {
        return new CompoundPredicateInfo(evaluator.getSlicerTuples(), evaluator.getMembers()[0], evaluator);
    }
}
