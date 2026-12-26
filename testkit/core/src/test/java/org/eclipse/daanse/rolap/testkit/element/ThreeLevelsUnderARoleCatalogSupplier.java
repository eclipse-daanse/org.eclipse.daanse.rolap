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

import static org.eclipse.daanse.rolap.mapping.model.provider.util.Expressions.mdx;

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
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessCatalogGrant;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessRole;
import org.eclipse.daanse.rolap.mapping.model.access.common.CatalogAccess;
import org.eclipse.daanse.rolap.mapping.model.access.common.CommonFactory;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessCubeGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessHierarchyGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessMemberGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.CubeAccess;
import org.eclipse.daanse.rolap.mapping.model.access.olap.HierarchyAccess;
import org.eclipse.daanse.rolap.mapping.model.access.olap.MemberAccess;
import org.eclipse.daanse.rolap.mapping.model.access.olap.OlapFactory;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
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
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.RollupPolicy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.Level;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.eclipse.daanse.rolap.mapping.model.provider.CatalogMappingSupplier;
import org.eclipse.daanse.rolap.testkit.core.FixtureSql;

/**
 * Three levels, and a role that denies one district -- so a member in the middle of the hierarchy stands
 * in for another, not only the one at the top.
 *
 * <pre>
 *  GEO(COUNTRY, CITY, DISTRICT)      SALES(DISTRICT, SOLD)
 *
 *  Geo                    Sold       role partOfBerlin sees
 *  DE                       35         DE rolled up over what it may see: 15
 *    Berlin                 30           Berlin rolled up: 10
 *      Mitte                10             Mitte
 *      Nord                 20             -- locked away
 *    Jena                    5           Jena, plainly
 *      Ost                   5             Ost
 *  FR                        7         -- no grant, out of reach
 *    Paris                   7
 *      Centre                7
 * </pre>
 *
 * Both DE and Berlin have a descendant the role hides, so both are rolled up. Berlin is the one that
 * matters: it is a child of the member a query asks about, so whatever a subcube does with children meets
 * a stand-in there.
 */
public class ThreeLevelsUnderARoleCatalogSupplier implements CatalogMappingSupplier {

    public static final String CATALOG_NAME = "ThreeLevelsUnderARoleCatalog";
    public static final String CUBE = "Sales";
    public static final String ROLE = "partOfBerlin";

    private final Schema databaseSchema;
    private final Catalog catalog;

    public ThreeLevelsUnderARoleCatalogSupplier() {
        RelationalFactory rf = RelationalFactory.eINSTANCE;

        Column geoCountry = rf.createColumn();
        geoCountry.setName("COUNTRY");
        geoCountry.setType(SQLSimpleTypes.varcharType(20));

        Column geoCity = rf.createColumn();
        geoCity.setName("CITY");
        geoCity.setType(SQLSimpleTypes.varcharType(20));

        Column geoDistrict = rf.createColumn();
        geoDistrict.setName("DISTRICT");
        geoDistrict.setType(SQLSimpleTypes.varcharType(20));

        Table geoTable = rf.createTable();
        geoTable.setName("GEO");
        geoTable.getFeature().addAll(List.of(geoCountry, geoCity, geoDistrict));

        Column salesDistrict = rf.createColumn();
        salesDistrict.setName("DISTRICT");
        salesDistrict.setType(SQLSimpleTypes.varcharType(20));

        Column sold = rf.createColumn();
        sold.setName("SOLD");
        sold.setType(SQLSimpleTypes.Sql99.doublePrecisionType());

        Table salesTable = rf.createTable();
        salesTable.setName("SALES");
        salesTable.getFeature().addAll(List.of(salesDistrict, sold));

        databaseSchema = rf.createSchema();
        databaseSchema.getOwnedElement().addAll(List.of(geoTable, salesTable));

        TableSource geoSource = SourceFactory.eINSTANCE.createTableSource();
        geoSource.setTable(geoTable);

        TableSource salesSource = SourceFactory.eINSTANCE.createTableSource();
        salesSource.setTable(salesTable);

        Level countryLevel = LevelFactory.eINSTANCE.createLevel();
        countryLevel.setName("Country");
        countryLevel.setColumn(geoCountry);

        Level cityLevel = LevelFactory.eINSTANCE.createLevel();
        cityLevel.setName("City");
        cityLevel.setColumn(geoCity);

        Level districtLevel = LevelFactory.eINSTANCE.createLevel();
        districtLevel.setName("District");
        districtLevel.setColumn(geoDistrict);

        ExplicitHierarchy geoHierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
        geoHierarchy.setName("Geo");
        geoHierarchy.setPrimaryKey(geoDistrict);
        geoHierarchy.setSource(geoSource);
        geoHierarchy.getLevels().addAll(List.of(countryLevel, cityLevel, districtLevel));

        StandardDimension geo = DimensionFactory.eINSTANCE.createStandardDimension();
        geo.setName("Geo");
        geo.getHierarchies().add(geoHierarchy);

        SumMeasure soldMeasure = MeasureFactory.eINSTANCE.createSumMeasure();
        soldMeasure.setName("Sold");
        soldMeasure.setColumn(sold);

        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(soldMeasure);

        DimensionConnector geoUse = DimensionFactory.eINSTANCE.createDimensionConnector();
        geoUse.setDimension(geo);
        geoUse.setForeignKey(salesDistrict);
        geoUse.setLevel(districtLevel);

        PhysicalCube sales = CubeFactory.eINSTANCE.createPhysicalCube();
        sales.setName(CUBE);
        sales.setSource(salesSource);
        sales.getMeasureGroups().add(group);
        sales.getDimensionConnectors().add(geoUse);

        AccessMemberGrant grantCountry = OlapFactory.eINSTANCE.createAccessMemberGrant();
        grantCountry.setMember(mdx("[Geo].[Geo].[DE]"));
        grantCountry.setMemberAccess(MemberAccess.ALL);

        AccessMemberGrant lockDistrict = OlapFactory.eINSTANCE.createAccessMemberGrant();
        lockDistrict.setMember(mdx("[Geo].[Geo].[DE].[Berlin].[Nord]"));
        lockDistrict.setMemberAccess(MemberAccess.NONE);

        AccessHierarchyGrant hierarchyGrant = OlapFactory.eINSTANCE.createAccessHierarchyGrant();
        hierarchyGrant.setHierarchy(geoHierarchy);
        hierarchyGrant.setHierarchyAccess(HierarchyAccess.CUSTOM);
        hierarchyGrant.setRollupPolicy(RollupPolicy.PARTIAL);
        hierarchyGrant.getMemberGrants().addAll(List.of(grantCountry, lockDistrict));

        AccessCubeGrant cubeGrant = OlapFactory.eINSTANCE.createAccessCubeGrant();
        cubeGrant.setCube(sales);
        cubeGrant.setCubeAccess(CubeAccess.ALL);
        cubeGrant.getHierarchyGrants().add(hierarchyGrant);

        AccessCatalogGrant catalogGrant = CommonFactory.eINSTANCE.createAccessCatalogGrant();
        catalogGrant.setCatalogAccess(CatalogAccess.ALL);
        catalogGrant.getCubeGrants().add(cubeGrant);

        AccessRole role = CommonFactory.eINSTANCE.createAccessRole();
        role.setName(ROLE);
        role.getAccessCatalogGrants().add(catalogGrant);

        catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName(CATALOG_NAME);
        catalog.getOwnedElement().add(databaseSchema);
        catalog.getOwnedElement().addAll(List.of(geoSource, salesSource, countryLevel, cityLevel, districtLevel,
                geoHierarchy, geo, sales));
        catalog.getImportedElement().add(role);
    }

    public Schema schema() {
        return databaseSchema;
    }

    /** Five districts in four cities in two countries, one sale each. */
    public static void insertRows(DataSource dataSource) throws SQLException {
        try (Connection jdbc = dataSource.getConnection()) {
            try (PreparedStatement ps = jdbc.prepareStatement(
                    FixtureSql.quoted(jdbc, "insert into \"GEO\" (\"COUNTRY\", \"CITY\", \"DISTRICT\") values (?, ?, ?)"))) {
                for (String[] row : new String[][] { { "DE", "Berlin", "Mitte" }, { "DE", "Berlin", "Nord" },
                        { "DE", "Jena", "Ost" }, { "FR", "Paris", "Centre" } }) {
                    ps.setString(1, row[0]);
                    ps.setString(2, row[1]);
                    ps.setString(3, row[2]);
                    ps.executeUpdate();
                }
            }
            try (PreparedStatement ps = jdbc
                    .prepareStatement(FixtureSql.quoted(jdbc, "insert into \"SALES\" (\"DISTRICT\", \"SOLD\") values (?, ?)"))) {
                for (Object[] row : new Object[][] { { "Mitte", 10d }, { "Nord", 20d }, { "Ost", 5d },
                        { "Centre", 7d } }) {
                    ps.setString(1, (String) row[0]);
                    ps.setDouble(2, (Double) row[1]);
                    ps.executeUpdate();
                }
            }
        }
    }

    @Override
    public Catalog get() {
        return catalog;
    }
}
