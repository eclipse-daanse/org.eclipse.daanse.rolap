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

import static org.eclipse.daanse.rolap.mapping.model.provider.util.Expressions.mdx;

import java.net.URL;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.check.runtime.api.OlapCheckSuiteSupplier;
import org.eclipse.daanse.rolap.mapping.instance.api.CatalogTestInstance;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.relational.ColumnInternalDataType;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.JoinedQueryElement;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.VirtualCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.StandardDimension;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMember;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMemberProperty;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;

/**
 * The shop of the slicer tests the SQL way: the cube the memory way builds in the olap repository, over tables. The
 * cube Shop joins four cubes of their own fact tables, one measure group each: Sales (ordered, paid, product, store),
 * Goal (ordered at the year, store), Stock (product, store, the unrelated dimensions not ignored) and Budget
 * (ordered, store, version, currency). The cube Lines reads the sales as order lines, a dimension of the fact table
 * itself. The order and payment dates are two uses of one time dimension whose years
 * are a table of their own, so that the goals join at the year without counting a year once per month.
 */
public final class ShopCatalog implements CatalogTestInstance {

    static final String CUBE = "Shop";

    @Override
    public String name() {
        return "ShopCatalog";
    }

    @Override
    public OlapCheckSuiteSupplier checkSuiteSupplier() {
        return null;
    }

    @Override
    public Map<String, URL> csvResources() {
        Map<String, URL> csv = new LinkedHashMap<>();
        for (String table : List.of("time_year", "time_month", "product", "store", "plan_version", "currency", "sales",
                "goal", "stock", "budget")) {
            csv.put(table, ShopCatalog.class.getResource("data/" + table + ".csv"));
        }
        return csv;
    }

    @Override
    public CatalogMappingSupplier mappingSupplier() {
        return ShopCatalog::catalog;
    }

    private static Catalog catalog() {
        Schema schema = RelationalFactory.eINSTANCE.createSchema();

        Table timeYear = table(schema, "time_year");
        Column yearName = text(timeYear, "year_name");
        Table timeMonth = table(schema, "time_month");
        Column monthKey = text(timeMonth, "month_key");
        Column monthYear = text(timeMonth, "month_year");
        Table product = table(schema, "product");
        Column code = text(product, "code");
        Column category = text(product, "category");
        Column subcategory = text(product, "subcategory");
        Table store = table(schema, "store");
        Column city = text(store, "city");
        Column country = text(store, "country");
        Column storeFormat = text(store, "store_format");
        Table planVersion = table(schema, "plan_version");
        Column versionName = text(planVersion, "version_name");
        Table currency = table(schema, "currency");
        Column currencyCode = text(currency, "currency_code");

        Level calendarYear = level("Year", yearName);
        ExplicitHierarchy calendar = hierarchy("Calendar", "All Periods", monthKey,
                join(timeMonth, monthYear, timeYear, yearName), calendarYear, level("Month", monthKey));
        ExplicitHierarchy year = hierarchy("Year", "All Years", monthKey, join(timeMonth, monthYear, timeYear, yearName),
                level("Year", yearName));
        StandardDimension time = dimension("Time", calendar, year);

        ExplicitHierarchy code1 = hierarchy("Code", "All Codes", code, source(product), level("Code", code));
        code1.setVisible(false);
        StandardDimension productDimension = dimension("Product",
                hierarchy("Range", "All Products", code, source(product), level("Category", category),
                        level("Subcategory", subcategory), level("Code", code)),
                hierarchy("Category", "All Categories", code, source(product), level("Category", category)),
                hierarchy("Subcategory", "All Subcategories", code, source(product), level("Subcategory", subcategory)),
                code1);
        StandardDimension storeDimension = dimension("Store",
                hierarchy("Geography", "All Stores", city, source(store), level("Country", country), level("City", city)),
                hierarchy("Country", "All Countries", city, source(store), level("Country", country)),
                hierarchy("City", "All Cities", city, source(store), level("City", city)),
                hierarchy("Format", "All Formats", city, source(store), level("Format", storeFormat)));
        ExplicitHierarchy version = hierarchy("Version", null, versionName, source(planVersion),
                level("Version", versionName));
        version.setDefaultMember("[Version].[Version].[Actual]");
        StandardDimension versionDimension = dimension("Version", version);
        ExplicitHierarchy currencyHierarchy = hierarchy("Currency", "All Currencies", currencyCode, source(currency),
                level("Currency", currencyCode));
        currencyHierarchy.setDefaultMember("[Currency].[Currency].[EUR]");
        StandardDimension currencyDimension = dimension("Currency", currencyHierarchy);

        Table salesFact = table(schema, "sales");
        Column salesOrdered = text(salesFact, "ordered_month");
        Column salesPaid = text(salesFact, "paid_month");
        Column salesCode = text(salesFact, "code");
        Column salesCity = text(salesFact, "city");
        SumMeasure revenue = sum("Revenue", number(salesFact, "revenue"));
        DimensionConnector ordered = connector("Ordered", time, salesOrdered);
        DimensionConnector paid = connector("Paid", time, salesPaid);
        DimensionConnector productUse = connector("Product", productDimension, salesCode);
        DimensionConnector storeUse = connector("Store", storeDimension, salesCity);
        PhysicalCube sales = cube("Sales", salesFact, revenue, ordered, paid, productUse, storeUse);

        Table goalFact = table(schema, "goal");
        Column goalYear = text(goalFact, "ordered_year");
        Column goalCity = text(goalFact, "city");
        SumMeasure goalMeasure = sum("Goal", number(goalFact, "goal"));
        DimensionConnector goalOrdered = connector("Ordered", time, goalYear);
        goalOrdered.setLevel(calendarYear);
        PhysicalCube goal = cube("Goal", goalFact, goalMeasure, goalOrdered,
                connector("Store", storeDimension, goalCity));

        Table stockFact = table(schema, "stock");
        Column stockCode = text(stockFact, "code");
        Column stockCity = text(stockFact, "city");
        SumMeasure units = sum("Units", number(stockFact, "units"));
        PhysicalCube stock = cube("Stock", stockFact, units, connector("Product", productDimension, stockCode),
                connector("Store", storeDimension, stockCity));

        Table budgetFact = table(schema, "budget");
        Column budgetOrdered = text(budgetFact, "ordered_month");
        Column budgetCity = text(budgetFact, "city");
        Column budgetVersion = text(budgetFact, "version_name");
        Column budgetCurrency = text(budgetFact, "currency_code");
        SumMeasure budgetMeasure = sum("Budget", number(budgetFact, "budget"));
        DimensionConnector versionUse = connector("Version", versionDimension, budgetVersion);
        DimensionConnector currencyUse = connector("Currency", currencyDimension, budgetCurrency);
        PhysicalCube budget = cube("Budget", budgetFact, budgetMeasure, connector("Ordered", time, budgetOrdered),
                connector("Store", storeDimension, budgetCity), versionUse, currencyUse);

        VirtualCube shop = CubeFactory.eINSTANCE.createVirtualCube();
        shop.setName(CUBE);
        shop.getCubeUsages().addAll(List.of(usage(sales, true), usage(goal, true), usage(stock, false),
                usage(budget, true)));
        // the joined cube refers to the dimension uses of the cubes it takes each dimension from
        shop.getDimensionConnectors().addAll(List.of(ordered, paid, productUse, storeUse, versionUse, currencyUse));
        shop.getReferencedMeasures().addAll(List.of(revenue, goalMeasure, units, budgetMeasure));
        CalculatedMember margin = measure("Margin", "[Measures].[Revenue] * 0.2");
        CalculatedMemberProperty group = LevelFactory.eINSTANCE.createCalculatedMemberProperty();
        group.setName("ASSOCIATED_MEASURE_GROUP");
        group.setValue("Sales");
        margin.getCalculatedMemberProperties().add(group);
        shop.getCalculatedMembers().addAll(List.of(margin, measure("Revenue per Goal", "[Measures].[Revenue] / [Measures].[Goal]")));

        // the order lines are the facts themselves: a dimension without a table of its own
        ExplicitHierarchy line = hierarchy("Line", "All Lines", null, null, level("Code", salesLineCode(salesFact)));
        PhysicalCube lines = cube("Lines", salesFact, sum("Line Revenue", salesFact.getFeature().stream()
                .filter(Column.class::isInstance).map(Column.class::cast)
                .filter(column -> "revenue".equals(column.getName())).findFirst().orElseThrow()),
                connector("Line", dimension("Line", line), null), connector("Store", storeDimension, salesCity));

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("Shop");
        catalog.getImportedElement().add(schema);
        catalog.getImportedElement().addAll(List.of(sales, goal, stock, budget, shop, lines));
        return catalog;
    }

    private static Table table(Schema schema, String name) {
        Table table = RelationalFactory.eINSTANCE.createTable();
        table.setName(name);
        schema.getOwnedElement().add(table);
        return table;
    }

    private static Column text(Table table, String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.varcharType(30));
        table.getFeature().add(column);
        return column;
    }

    private static Column number(Table table, String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.Sql99.integerType());
        table.getFeature().add(column);
        return column;
    }

    private static Column salesLineCode(Table salesFact) {
        return salesFact.getFeature().stream().filter(Column.class::isInstance).map(Column.class::cast)
                .filter(column -> "code".equals(column.getName())).findFirst().orElseThrow();
    }

    private static TableSource source(Table table) {
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(table);
        return source;
    }

    /** The months, each joined to its year. */
    private static JoinSource join(Table months, Column monthYear, Table years, Column yearName) {
        JoinedQueryElement left = SourceFactory.eINSTANCE.createJoinedQueryElement();
        left.setKey(monthYear);
        left.setSource(source(months));
        JoinedQueryElement right = SourceFactory.eINSTANCE.createJoinedQueryElement();
        right.setKey(yearName);
        right.setSource(source(years));
        JoinSource join = SourceFactory.eINSTANCE.createJoinSource();
        join.setLeft(left);
        join.setRight(right);
        return join;
    }

    private static Level level(String name, Column column) {
        Level level = LevelFactory.eINSTANCE.createLevel();
        level.setName(name);
        level.setColumn(column);
        level.setColumnType(ColumnInternalDataType.STRING);
        level.setUniqueMembers(false);
        return level;
    }

    /** A hierarchy; without an All member when no name is given for it. */
    private static ExplicitHierarchy hierarchy(String name, String allMember, Column primaryKey,
            RelationalSource source, Level... levels) {
        ExplicitHierarchy hierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
        hierarchy.setName(name);
        hierarchy.setHasAll(allMember != null);
        if (allMember != null) {
            hierarchy.setAllMemberName(allMember);
        }
        hierarchy.setPrimaryKey(primaryKey);
        hierarchy.setSource(source);
        hierarchy.getLevels().addAll(List.of(levels));
        return hierarchy;
    }

    private static StandardDimension dimension(String name, ExplicitHierarchy... hierarchies) {
        StandardDimension dimension = DimensionFactory.eINSTANCE.createStandardDimension();
        dimension.setName(name);
        dimension.getHierarchies().addAll(List.of(hierarchies));
        return dimension;
    }

    private static DimensionConnector connector(String name, StandardDimension dimension, Column foreignKey) {
        DimensionConnector connector = DimensionFactory.eINSTANCE.createDimensionConnector();
        connector.setDimension(dimension);
        connector.setOverrideDimensionName(name);
        connector.setForeignKey(foreignKey);
        return connector;
    }

    private static SumMeasure sum(String name, Column column) {
        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName(name);
        measure.setColumn(column);
        return measure;
    }

    private static PhysicalCube cube(String name, Table fact, SumMeasure measure, DimensionConnector... connectors) {
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);
        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName(name);
        cube.setSource(source(fact));
        cube.getDimensionConnectors().addAll(List.of(connectors));
        cube.getMeasureGroups().add(group);
        return cube;
    }

    private static CubeConnector usage(PhysicalCube cube, boolean ignoreUnrelatedDimensions) {
        CubeConnector usage = CubeFactory.eINSTANCE.createCubeConnector();
        usage.setCube(cube);
        usage.setIgnoreUnrelatedDimensions(ignoreUnrelatedDimensions);
        return usage;
    }

    private static CalculatedMember measure(String name, String formula) {
        CalculatedMember member = LevelFactory.eINSTANCE.createCalculatedMember();
        member.setName(name);
        member.setFormula(mdx(formula));
        return member;
    }
}
