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
package org.eclipse.daanse.rolap;

import static org.eclipse.daanse.rolap.mapping.model.provider.util.Expressions.mdx;

import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.check.runtime.api.OlapCheckSuiteSupplier;
import org.eclipse.daanse.rolap.mapping.instance.api.CatalogTestInstance;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessCatalogGrant;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessRole;
import org.eclipse.daanse.rolap.mapping.model.access.common.CatalogAccess;
import org.eclipse.daanse.rolap.mapping.model.access.common.CommonFactory;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.relational.ColumnInternalDataType;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.StandardDimension;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMember;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;

/**
 * One cube of sales per city (Jena 42, Munich 7), a role {@code Guest} that sees nothing and a role
 * {@code Analyst} that sees everything. The variants differ only in the catalog's default access role.
 */
final class DefaultAccessRoleCatalog {

    static final String CUBE = "Sales";
    static final String GUEST = "Guest";
    static final String ANALYST = "Analyst";
    static final String VISITOR = "Visitor";

    private DefaultAccessRoleCatalog() {
    }

    /** {@code Guest} is the default access role: a caller that names no role sees nothing. */
    public static final class GuestByDefault extends Base {
        @Override
        public String name() {
            return "DefaultAccessRoleTest.GuestByDefault";
        }

        @Override
        public CatalogMappingSupplier mappingSupplier() {
            return () -> {
                Catalog catalog = catalog();
                catalog.setDefaultAccessRole(role(catalog, GUEST));
                return catalog;
            };
        }
    }

    /** The default access role is a role the catalog neither owns nor imports, so the catalog does not load. */
    public static final class ForeignDefault extends Base {
        @Override
        public String name() {
            return "DefaultAccessRoleTest.ForeignDefault";
        }

        @Override
        public CatalogMappingSupplier mappingSupplier() {
            return () -> {
                Catalog catalog = catalog();
                AccessRole visitor = CommonFactory.eINSTANCE.createAccessRole();
                visitor.setName(VISITOR);
                visitor.getAccessCatalogGrants().add(catalogGrant(CatalogAccess.ALL));
                catalog.setDefaultAccessRole(visitor);
                return catalog;
            };
        }
    }

    private abstract static class Base implements CatalogTestInstance {
        @Override
        public OlapCheckSuiteSupplier checkSuiteSupplier() {
            return null;
        }

        @Override
        public Map<String, URL> csvResources() {
            Map<String, URL> csv = new LinkedHashMap<>();
            csv.put("store", DefaultAccessRoleCatalog.class.getResource("defaultaccessroletest/data/store.csv"));
            csv.put("sales", DefaultAccessRoleCatalog.class.getResource("defaultaccessroletest/data/sales.csv"));
            return csv;
        }
    }

    private static Catalog catalog() {
        Column storeId = column("store_id", false);
        Column city = column("city", true);
        Table store = RelationalFactory.eINSTANCE.createTable();
        store.setName("store");
        store.getFeature().add(storeId);
        store.getFeature().add(city);

        Column salesStoreId = column("store_id", false);
        Column amount = column("amount", false);
        Table sales = RelationalFactory.eINSTANCE.createTable();
        sales.setName("sales");
        sales.getFeature().add(salesStoreId);
        sales.getFeature().add(amount);

        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.getOwnedElement().add(store);
        schema.getOwnedElement().add(sales);

        Level cityLevel = LevelFactory.eINSTANCE.createLevel();
        cityLevel.setName("City");
        cityLevel.setColumn(city);
        cityLevel.setColumnType(ColumnInternalDataType.STRING);
        cityLevel.setUniqueMembers(true);

        TableSource storeSource = SourceFactory.eINSTANCE.createTableSource();
        storeSource.setTable(store);
        ExplicitHierarchy storeHierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
        storeHierarchy.setName("Store");
        storeHierarchy.setHasAll(true);
        storeHierarchy.setAllMemberName("All Stores");
        storeHierarchy.setPrimaryKey(storeId);
        storeHierarchy.setSource(storeSource);
        storeHierarchy.getLevels().add(cityLevel);

        StandardDimension storeDimension = DimensionFactory.eINSTANCE.createStandardDimension();
        storeDimension.setName("Store");
        storeDimension.getHierarchies().add(storeHierarchy);

        DimensionConnector storeConnector = DimensionFactory.eINSTANCE.createDimensionConnector();
        storeConnector.setDimension(storeDimension);
        storeConnector.setOverrideDimensionName("Store");
        storeConnector.setForeignKey(salesStoreId);

        SumMeasure amountMeasure = MeasureFactory.eINSTANCE.createSumMeasure();
        amountMeasure.setName("Amount");
        amountMeasure.setColumn(amount);
        MeasureGroup measureGroup = CubeFactory.eINSTANCE.createMeasureGroup();
        measureGroup.getMeasures().add(amountMeasure);

        CalculatedMember doubled = LevelFactory.eINSTANCE.createCalculatedMember();
        doubled.setName("Amount Doubled");
        doubled.setFormula(mdx("[Measures].[Amount] * 2"));

        TableSource salesSource = SourceFactory.eINSTANCE.createTableSource();
        salesSource.setTable(sales);
        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName(CUBE);
        cube.setSource(salesSource);
        cube.getDimensionConnectors().add(storeConnector);
        cube.getMeasureGroups().add(measureGroup);
        cube.getCalculatedMembers().add(doubled);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("DefaultAccessRole");
        catalog.getImportedElement().add(schema);
        catalog.getImportedElement().add(cube);
        catalog.getOwnedElement().add(ownedRole(GUEST, CatalogAccess.NONE));
        catalog.getOwnedElement().add(ownedRole(ANALYST, CatalogAccess.ALL));
        return catalog;
    }

    private static AccessRole ownedRole(String name, CatalogAccess access) {
        AccessRole role = CommonFactory.eINSTANCE.createAccessRole();
        role.setName(name);
        role.getAccessCatalogGrants().add(catalogGrant(access));
        return role;
    }

    private static AccessCatalogGrant catalogGrant(CatalogAccess access) {
        AccessCatalogGrant grant = CommonFactory.eINSTANCE.createAccessCatalogGrant();
        grant.setCatalogAccess(access);
        return grant;
    }

    private static AccessRole role(Catalog catalog, String name) {
        return catalog.getOwnedElement().stream().filter(AccessRole.class::isInstance).map(AccessRole.class::cast)
                .filter(role -> name.equals(role.getName())).findFirst().orElseThrow();
    }

    private static Column column(String name, boolean text) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(text ? SQLSimpleTypes.varcharType(30) : SQLSimpleTypes.Sql99.integerType());
        return column;
    }
}
