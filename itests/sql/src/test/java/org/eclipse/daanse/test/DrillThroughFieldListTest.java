/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2003-2005 Julian Hyde
 * Copyright (C) 2005-2017 Hitachi Vantara
 * All Rights Reserved.
 *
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
package org.eclipse.daanse.test;

import static org.eclipse.daanse.rolap.testkit.assertions.DatabaseProduct.getDatabaseProduct;
import static org.eclipse.daanse.rolap.testkit.assertions.Dialect.getDialect;
import static org.eclipse.daanse.rolap.testkit.assertions.Mdx.executeQuery;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.result.Result;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.runtime.RuntimeCell;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.testkit.assertions.SqlAssert;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapConfig;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Test drillthrought operation with specified field list.
 * If a field list was specified that means that
 * the MDX is a DRILLTHROUGH operation and
 * includes a RETURN clause.
 *
 * @author Yury_Bakhmutski
 * @since Nov 18, 2015
 */
// the measures of the group first, then the dimensions, as Analysis Services orders a drill-through without RETURN
// the pins hold on MySQL, MariaDB and Oracle, the dialects whose SQL text they name
@RolapContextTest(FoodmartTestInstance.class)
class DrillThroughFieldListTest {

  @AfterEach
  public void afterEach() {
  }

  @Test
  @RolapConfig(key = ConfigConstants.GENERATE_FORMATTED_SQL, value = "true", type = Boolean.class)
  void testOneJoin(Context<?> context) {
    String mdx = "SELECT\n"
        + "[Measures].[Unit Sales] ON COLUMNS,\n"
        + "[Time].[Quarter].[Q1] ON ROWS\n"
        + "FROM [Sales]";
    Result result = executeQuery(context.getConnectionWithDefaultRole(), mdx);

    RuntimeCell rCell = (RuntimeCell)result.getCell(new int[] { 0, 0 });

    assertTrue(rCell.canDrillThrough());

    OlapElement returnMeasureAttribute = result.getAxes()[0]
        .getPositions().get(0).get(0);
    OlapElement returnLevelAttribute = result.getAxes()[1]
        .getPositions().get(0).get(0).getLevel();

    List<OlapElement> attributes = Arrays
        .asList(returnMeasureAttribute, returnLevelAttribute);

    String expectedSql;
    Connection connection = context.getConnectionWithDefaultRole();
    switch (getDatabaseProduct(getDialect(connection).name())) {
    case MARIADB:
    case MYSQL:
        expectedSql =
            "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales,\n"
            + "    time_by_day.quarter as Quarter\n"
            + "from\n"
            + "    sales_fact_1997 as sales_fact_1997\n"
            + "join\n"
            + "    time_by_day as time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    time_by_day.quarter = 'Q1'\n"
            + "order by\n"
                + (getDialect(connection).requiresOrderByAlias()
                ? "    Quarter ASC"
                : "    time_by_day.quarter ASC");
        break;
    case ORACLE:
        expectedSql =
            "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales,\n"
            + "    time_by_day.quarter as Quarter\n"
            + "from\n"
            + "    sales_fact_1997 sales_fact_1997\n"
            + "join\n"
            + "    time_by_day time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    time_by_day.quarter = 'Q1'\n"
            + "order by\n"
            + "    time_by_day.quarter ASC";
        break;
    default:
        return;
    }

    String actual = rCell.drillThroughStatement(attributes, true);
    int expectedRowsNumber = 21588;

    SqlAssert.assertSqlEqualsIgnoreFormatting(connection, expectedSql, actual, expectedRowsNumber);
  }

  @Test
  @RolapConfig(key = ConfigConstants.GENERATE_FORMATTED_SQL, value = "true", type = Boolean.class)
  void testOneJoinTwoMeasures(Context<?> context) {
    String mdx = "SELECT\n"
        + "{[Measures].[Unit Sales], [Measures].[Store Cost]} ON COLUMNS,\n"
        + "[Time].[Quarter].[Q1] ON ROWS\n"
        + "FROM [Sales]";
    Connection connection = context.getConnectionWithDefaultRole();
    Result result = executeQuery(connection, mdx);

    RuntimeCell rCell = (RuntimeCell)result.getCell(new int[] { 0, 0 });

    assertTrue(rCell.canDrillThrough());

    OlapElement unitSalesAttribute = result.getAxes()[0]
        .getPositions().get(0).get(0);
    OlapElement storeCostAttribute = result.getAxes()[0]
        .getPositions().get(1).get(0);
    OlapElement quarterAttribute = result.getAxes()[1]
        .getPositions().get(0).get(0).getLevel();

    List<OlapElement> attributes = Arrays
        .asList(unitSalesAttribute, storeCostAttribute, quarterAttribute);

    String expectedSql;
    switch (getDatabaseProduct(getDialect(connection).name())) {
    case MARIADB:
    case MYSQL:
        expectedSql =
            "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales,\n"
            + "    sales_fact_1997.store_cost as Store Cost,\n"
            + "    time_by_day.quarter as Quarter\n"
            + "from\n"
            + "    sales_fact_1997 as sales_fact_1997\n"
            + "join\n"
            + "    time_by_day as time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    time_by_day.quarter = 'Q1'\n"
            + "order by\n"
                + (getDialect(connection).requiresOrderByAlias()
                ? "    Quarter ASC"
                : "    time_by_day.quarter ASC");
        break;
    case ORACLE:
        expectedSql =
            "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales,\n"
            + "    sales_fact_1997.store_cost as Store Cost,\n"
            + "    time_by_day.quarter as Quarter\n"
            + "from\n"
            + "    sales_fact_1997 sales_fact_1997\n"
            + "join\n"
            + "    time_by_day time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    time_by_day.quarter = 'Q1'\n"
            + "order by\n"
            + "    time_by_day.quarter ASC";
        break;
    default:
        return;
    }

    String actual = rCell.drillThroughStatement(attributes, true);
    int expectedRowsNumber = 21588;

    SqlAssert.assertSqlEqualsIgnoreFormatting(connection, expectedSql, actual, expectedRowsNumber);
  }

  @Test
  @RolapConfig(key = ConfigConstants.GENERATE_FORMATTED_SQL, value = "true", type = Boolean.class)
  void testTwoJoins(Context<?> context) {
    String mdx = "SELECT\n"
        + "{[Measures].[Unit Sales], [Measures].[Store Cost]} ON COLUMNS,\n"
        + "NONEMPTYCROSSJOIN({[Time].[Quarter].[Q1]},"
        + " {[Product].[Product Name].[Good Imported Beer]}) ON ROWS\n"
        + "FROM [Sales]";
    Connection connection = context.getConnectionWithDefaultRole();
    Result result = executeQuery(connection, mdx);

    RuntimeCell rCell = (RuntimeCell)result.getCell(new int[] { 0, 0 });

    assertTrue(rCell.canDrillThrough());

    OlapElement unitSalesAttribute = result.getAxes()[0]
        .getPositions().get(0).get(0);
    OlapElement storeCostAttribute = result.getAxes()[0]
        .getPositions().get(1).get(0);
    OlapElement quarterAttribute = result.getAxes()[1]
        .getPositions().get(0).get(0).getLevel();

    List<OlapElement> attributes = Arrays
        .asList(unitSalesAttribute, storeCostAttribute, quarterAttribute);

    String expectedSql;
    switch (getDatabaseProduct(getDialect(connection).name())) {
    case MARIADB:
    case MYSQL:
        expectedSql = "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales,\n"
            + "    sales_fact_1997.store_cost as Store Cost,\n"
            + "    time_by_day.quarter as Quarter\n"
            + "from\n"
            + "    sales_fact_1997 as sales_fact_1997\n"
            + "join\n"
            + "    time_by_day as time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "join\n"
            + "    product as product\n"
            + "on\n"
            + "    sales_fact_1997.product_id = product.product_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    time_by_day.quarter = 'Q1'\n"
            + "and\n"
            + "    product.product_name = 'Good Imported Beer'\n"
            + "order by\n"
            + (getDialect(connection).requiresOrderByAlias()
                ? "    Quarter ASC"
                : "    time_by_day.quarter ASC");
        break;
    case ORACLE:
        expectedSql = "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales,\n"
            + "    sales_fact_1997.store_cost as Store Cost,\n"
            + "    time_by_day.quarter as Quarter\n"
            + "from\n"
            + "    sales_fact_1997 sales_fact_1997\n"
            + "join\n"
            + "    time_by_day time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "join\n"
            + "    product product\n"
            + "on\n"
            + "    sales_fact_1997.product_id = product.product_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    time_by_day.quarter = 'Q1'\n"
            + "and\n"
            + "    product.product_name = 'Good Imported Beer'\n"
            + "order by\n"
            + "    time_by_day.quarter ASC";
        break;
    default:
        return;
    }

    String actual = rCell.drillThroughStatement(attributes, true);
    int expectedRowsNumber = 7;

    SqlAssert.assertSqlEqualsIgnoreFormatting(connection, expectedSql, actual, expectedRowsNumber);
  }

  @Test
  @RolapConfig(key = ConfigConstants.GENERATE_FORMATTED_SQL, value = "true", type = Boolean.class)
  void testNoJoin(Context<?> context) {
    String mdx = "SELECT\n"
        + "Measures.[Store Sqft] on COLUMNS\n"
        + "FROM [Store]";
    Connection connection = context.getConnectionWithDefaultRole();
    Result result = executeQuery(connection, mdx);

    RuntimeCell rCell = (RuntimeCell)result.getCell(new int[] { 0 });

    assertTrue(rCell.canDrillThrough());

    OlapElement StoreSqftAttribute = result.getAxes()[0]
        .getPositions().get(0).get(0);

    List<OlapElement> attributes = Arrays
        .asList(StoreSqftAttribute);

    String expectedSql;
    switch (getDatabaseProduct(getDialect(connection).name())) {
    case MARIADB:
    case MYSQL:
        expectedSql =
            "select\n"
            + "    store.store_sqft as Store Sqft\n"
            + "from\n"
            + "    store as store";
        break;
    case ORACLE:
        expectedSql =
            "select\n"
            + "    store.store_sqft as Store Sqft\n"
            + "from\n"
            + "    store store";
        break;
    default:
        return;
    }

    String actual = rCell.drillThroughStatement(attributes, true);
    int expectedRowsNumber = 25;

    SqlAssert.assertSqlEqualsIgnoreFormatting(connection, expectedSql, actual, expectedRowsNumber);
  }

  @Test
  @RolapConfig(key = ConfigConstants.GENERATE_FORMATTED_SQL, value = "true", type = Boolean.class)
  void testVirtualCube(Context<?> context) {
    String mdx = " SELECT\n"
        + " [Measures].[Unit Sales] ON COLUMNS\n"
        + " FROM [Warehouse and Sales]\n"
        + " WHERE [Gender].[F]";
    Connection connection = context.getConnectionWithDefaultRole();
    Result result = executeQuery(connection, mdx);

    RuntimeCell rCell = (RuntimeCell)result.getCell(new int[] { 0 });

    assertTrue(rCell.canDrillThrough());

    OlapElement StoreSqftAttribute = result.getAxes()[0]
        .getPositions().get(0).get(0);

    List<OlapElement> attributes = Arrays
        .asList(StoreSqftAttribute);

    String expectedSql;
    switch (getDatabaseProduct(getDialect(connection).name())) {
    case MARIADB:
    case MYSQL:
        expectedSql = "select\n"
            + "    sales_fact_1997.unit_sales as Unit Sales\n"
            + "from\n"
            + "    sales_fact_1997 as sales_fact_1997\n"
            + "join\n"
            + "    time_by_day as time_by_day\n"
            + "on\n"
            + "    sales_fact_1997.time_id = time_by_day.time_id\n"
            + "join\n"
            + "    customer as customer\n"
            + "on\n"
            + "    sales_fact_1997.customer_id = customer.customer_id\n"
            + "where\n"
            + "    time_by_day.the_year = 1997\n"
            + "and\n"
            + "    customer.gender = 'F'";
        break;
    case ORACLE:
        expectedSql = "select\n"
             + "    sales_fact_1997.unit_sales as Unit Sales\n"
             + "from\n"
             + "    sales_fact_1997 sales_fact_1997\n"
             + "join\n"
             + "    time_by_day time_by_day\n"
             + "on\n"
             + "    sales_fact_1997.time_id = time_by_day.time_id\n"
             + "join\n"
             + "    customer customer\n"
             + "on\n"
             + "    sales_fact_1997.customer_id = customer.customer_id\n"
             + "where\n"
             + "    time_by_day.the_year = 1997\n"
             + "and\n"
             + "    customer.gender = 'F'";
        break;
    default:
        return;
    }

    String actual = rCell.drillThroughStatement(attributes, true);
    int expectedRowsNumber = 42831;

    SqlAssert.assertSqlEqualsIgnoreFormatting(connection, expectedSql, actual, expectedRowsNumber);
  }
}
