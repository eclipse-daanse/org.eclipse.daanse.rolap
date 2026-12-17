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
package org.eclipse.daanse.rolap.testkit.element;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import javax.sql.DataSource;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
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
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;

/**
 * Two sets of facts, a third cube over one of them again, and two cubes drawing on them.
 *
 * <pre>
 *  PRODUCT(NAME)     SALES(PRODUCT, SOLD)      RETURNS(PRODUCT, RETURNED)
 *
 *  Sales      over SALES      Sold
 *  Returns    over RETURNS    Returned
 *  SalesAgain over SALES      SoldAgain          -- same table, a second dress
 *  Net        draws on Sales and Returns         -- two sets of facts
 *  Twice      draws on Sales and SalesAgain      -- one set, named twice
 * </pre>
 */
public class TwoFactSetsCatalogSupplier implements CatalogMappingSupplier {

    public static final String CATALOG_NAME = "TwoFactSetsCatalog";
    public static final String CUBE_SALES = "Sales";
    public static final String CUBE_OVER_TWO = "Net";
    public static final String CUBE_OVER_ONE_TWICE = "Twice";

    private final Schema databaseSchema;
    private final Catalog catalog;

    public TwoFactSetsCatalogSupplier() {
        RelationalFactory rf = RelationalFactory.eINSTANCE;

        Column productName = rf.createColumn();
        productName.setName("NAME");
        productName.setType(SQLSimpleTypes.varcharType(20));

        Table productTable = rf.createTable();
        productTable.setName("PRODUCT");
        productTable.getFeature().add(productName);

        Column salesProduct = rf.createColumn();
        salesProduct.setName("PRODUCT");
        salesProduct.setType(SQLSimpleTypes.varcharType(20));

        Column sold = rf.createColumn();
        sold.setName("SOLD");
        sold.setType(SQLSimpleTypes.Sql99.doublePrecisionType());

        Table salesTable = rf.createTable();
        salesTable.setName("SALES");
        salesTable.getFeature().addAll(List.of(salesProduct, sold));

        Column returnsProduct = rf.createColumn();
        returnsProduct.setName("PRODUCT");
        returnsProduct.setType(SQLSimpleTypes.varcharType(20));

        Column returned = rf.createColumn();
        returned.setName("RETURNED");
        returned.setType(SQLSimpleTypes.Sql99.doublePrecisionType());

        Table returnsTable = rf.createTable();
        returnsTable.setName("RETURNS");
        returnsTable.getFeature().addAll(List.of(returnsProduct, returned));

        databaseSchema = rf.createSchema();
        databaseSchema.getOwnedElement().addAll(List.of(productTable, salesTable, returnsTable));

        TableSource productSource = SourceFactory.eINSTANCE.createTableSource();
        productSource.setTable(productTable);

        TableSource salesSource = SourceFactory.eINSTANCE.createTableSource();
        salesSource.setTable(salesTable);

        // a source of its own over the same table: two cubes, one set of facts
        TableSource salesSourceAgain = SourceFactory.eINSTANCE.createTableSource();
        salesSourceAgain.setTable(salesTable);

        TableSource returnsSource = SourceFactory.eINSTANCE.createTableSource();
        returnsSource.setTable(returnsTable);

        Level productLevel = LevelFactory.eINSTANCE.createLevel();
        productLevel.setName("Product");
        productLevel.setColumn(productName);

        ExplicitHierarchy productHierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
        productHierarchy.setName("Product");
        productHierarchy.setPrimaryKey(productName);
        productHierarchy.setSource(productSource);
        productHierarchy.getLevels().add(productLevel);

        StandardDimension product = DimensionFactory.eINSTANCE.createStandardDimension();
        product.setName("Product");
        product.getHierarchies().add(productHierarchy);

        SumMeasure soldMeasure = MeasureFactory.eINSTANCE.createSumMeasure();
        soldMeasure.setName("Sold");
        soldMeasure.setColumn(sold);

        MeasureGroup salesGroup = CubeFactory.eINSTANCE.createMeasureGroup();
        salesGroup.getMeasures().add(soldMeasure);

        PhysicalCube sales = CubeFactory.eINSTANCE.createPhysicalCube();
        sales.setName(CUBE_SALES);
        sales.setSource(salesSource);
        sales.getMeasureGroups().add(salesGroup);
        sales.getDimensionConnectors().add(connector(product, salesProduct, productLevel));

        SumMeasure returnedMeasure = MeasureFactory.eINSTANCE.createSumMeasure();
        returnedMeasure.setName("Returned");
        returnedMeasure.setColumn(returned);

        MeasureGroup returnsGroup = CubeFactory.eINSTANCE.createMeasureGroup();
        returnsGroup.getMeasures().add(returnedMeasure);

        PhysicalCube returns = CubeFactory.eINSTANCE.createPhysicalCube();
        returns.setName("Returns");
        returns.setSource(returnsSource);
        returns.getMeasureGroups().add(returnsGroup);
        returns.getDimensionConnectors().add(connector(product, returnsProduct, productLevel));

        SumMeasure soldAgain = MeasureFactory.eINSTANCE.createSumMeasure();
        soldAgain.setName("SoldAgain");
        soldAgain.setColumn(sold);

        MeasureGroup againGroup = CubeFactory.eINSTANCE.createMeasureGroup();
        againGroup.getMeasures().add(soldAgain);

        PhysicalCube salesAgain = CubeFactory.eINSTANCE.createPhysicalCube();
        salesAgain.setName("SalesAgain");
        salesAgain.setSource(salesSourceAgain);
        salesAgain.getMeasureGroups().add(againGroup);
        salesAgain.getDimensionConnectors().add(connector(product, salesProduct, productLevel));

        VirtualCube net = CubeFactory.eINSTANCE.createVirtualCube();
        net.setName(CUBE_OVER_TWO);
        net.getReferencedMeasures().addAll(List.of(soldMeasure, returnedMeasure));
        net.getDimensionConnectors().add(connector(product, null, productLevel));

        VirtualCube twice = CubeFactory.eINSTANCE.createVirtualCube();
        twice.setName(CUBE_OVER_ONE_TWICE);
        twice.getReferencedMeasures().addAll(List.of(soldMeasure, soldAgain));
        twice.getDimensionConnectors().add(connector(product, null, productLevel));

        catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName(CATALOG_NAME);
        catalog.getOwnedElement().add(databaseSchema);
        catalog.getOwnedElement().addAll(List.of(productSource, salesSource, salesSourceAgain, returnsSource,
                productLevel, productHierarchy, product, sales, returns, salesAgain, net, twice));
    }

    private static DimensionConnector connector(StandardDimension dimension, Column foreignKey, Level level) {
        DimensionConnector connector = DimensionFactory.eINSTANCE.createDimensionConnector();
        connector.setDimension(dimension);
        if (foreignKey != null) {
            connector.setForeignKey(foreignKey);
            connector.setLevel(level);
        }
        return connector;
    }

    /** The CWM database schema, for {@code DatabaseLayer.apply}. */
    public Schema schema() {
        return databaseSchema;
    }

    /** One product, one sale, one return. */
    public static void insertRows(DataSource dataSource) throws SQLException {
        try (Connection jdbc = dataSource.getConnection()) {
            try (PreparedStatement ps = jdbc.prepareStatement("insert into \"PRODUCT\" (\"NAME\") values (?)")) {
                ps.setString(1, "Tea");
                ps.executeUpdate();
            }
            try (PreparedStatement ps = jdbc
                    .prepareStatement("insert into \"SALES\" (\"PRODUCT\", \"SOLD\") values (?, ?)")) {
                ps.setString(1, "Tea");
                ps.setDouble(2, 10);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = jdbc
                    .prepareStatement("insert into \"RETURNS\" (\"PRODUCT\", \"RETURNED\") values (?, ?)")) {
                ps.setString(1, "Tea");
                ps.setDouble(2, 2);
                ps.executeUpdate();
            }
        }
    }

    @Override
    public Catalog get() {
        return catalog;
    }
}
