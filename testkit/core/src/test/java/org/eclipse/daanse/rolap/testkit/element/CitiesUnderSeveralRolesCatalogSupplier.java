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
 * One country with four cities, and three roles over them: one that denies a city, and two named after a
 * person who may see a single city each.
 *
 * <pre>
 *  GEO(COUNTRY, CITY)       SALES(CITY, SOLD)
 *
 *  Geo              Sold     Partial sees    anna sees    bodo sees
 *  DE                 42       22              10           20
 *    Berlin           10         Berlin        Berlin        --
 *    Kiel              5         Kiel          --            --
 *    Hamburg           7         Hamburg       --            --
 *    Jena             20         -- denied     --            Jena
 * </pre>
 *
 * Three visible cities is what a set in the slicer needs: with one, a set and a single member cannot be told
 * apart. The two person-roles are what a union of roles is for -- named together they add up, and that is
 * how a caller standing in for both is served without an identity per session.
 */
public class CitiesUnderSeveralRolesCatalogSupplier implements CatalogMappingSupplier {

    public static final String CATALOG_NAME = "CitiesUnderSeveralRolesCatalog";
    public static final String CUBE = "Sales";
    /** Sees the country without one of its cities. */
    public static final String ROLE_PARTIAL = "Partial";
    /** Sees Berlin and nothing else. */
    public static final String ROLE_ANNA = "anna";
    /** Sees Jena and nothing else. */
    public static final String ROLE_BODO = "bodo";
    /**
     * Sees the whole hierarchy, so a comparison has a baseline. A connection on this art must name a role,
     * so "without a role" is said with a role that restricts nothing.
     */
    public static final String ROLE_WHOLE = "Whole";

    private final Schema databaseSchema;
    private final Catalog catalog;

    public CitiesUnderSeveralRolesCatalogSupplier() {
        RelationalFactory rf = RelationalFactory.eINSTANCE;

        Column geoCountry = rf.createColumn();
        geoCountry.setName("COUNTRY");
        geoCountry.setType(SQLSimpleTypes.varcharType(20));

        Column geoCity = rf.createColumn();
        geoCity.setName("CITY");
        geoCity.setType(SQLSimpleTypes.varcharType(20));

        Table geoTable = rf.createTable();
        geoTable.setName("GEO");
        geoTable.getFeature().addAll(List.of(geoCountry, geoCity));

        Column salesCity = rf.createColumn();
        salesCity.setName("CITY");
        salesCity.setType(SQLSimpleTypes.varcharType(20));

        Column sold = rf.createColumn();
        sold.setName("SOLD");
        sold.setType(SQLSimpleTypes.Sql99.doublePrecisionType());

        Table salesTable = rf.createTable();
        salesTable.setName("SALES");
        salesTable.getFeature().addAll(List.of(salesCity, sold));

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

        ExplicitHierarchy geoHierarchy = HierarchyFactory.eINSTANCE.createExplicitHierarchy();
        geoHierarchy.setName("Geo");
        geoHierarchy.setPrimaryKey(geoCity);
        geoHierarchy.setSource(geoSource);
        geoHierarchy.getLevels().addAll(List.of(countryLevel, cityLevel));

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
        geoUse.setForeignKey(salesCity);
        geoUse.setLevel(cityLevel);

        PhysicalCube sales = CubeFactory.eINSTANCE.createPhysicalCube();
        sales.setName(CUBE);
        sales.setSource(salesSource);
        sales.getMeasureGroups().add(group);
        sales.getDimensionConnectors().add(geoUse);

        AccessRole partial = role(ROLE_PARTIAL, geoHierarchy, sales, grant("[Geo].[Geo].[DE]", MemberAccess.ALL),
                grant("[Geo].[Geo].[DE].[Jena]", MemberAccess.NONE));
        AccessRole anna = role(ROLE_ANNA, geoHierarchy, sales,
                grant("[Geo].[Geo].[DE].[Berlin]", MemberAccess.ALL));
        AccessRole bodo = role(ROLE_BODO, geoHierarchy, sales,
                grant("[Geo].[Geo].[DE].[Jena]", MemberAccess.ALL));
        AccessRole whole = wholeHierarchyRole(ROLE_WHOLE, geoHierarchy, sales);

        catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName(CATALOG_NAME);
        catalog.getOwnedElement().add(databaseSchema);
        catalog.getOwnedElement().addAll(List.of(geoSource, salesSource, countryLevel, cityLevel, geoHierarchy,
                geo, sales));
        catalog.getImportedElement().addAll(List.of(partial, anna, bodo, whole));
    }

    private static AccessMemberGrant grant(String member, MemberAccess access) {
        AccessMemberGrant grant = OlapFactory.eINSTANCE.createAccessMemberGrant();
        grant.setMember(mdx(member));
        grant.setMemberAccess(access);
        return grant;
    }

    /** A role that grants the hierarchy as custom with partial rollup, and these members of it. */
    private static AccessRole role(String name, ExplicitHierarchy hierarchy, PhysicalCube cube,
            AccessMemberGrant... grants) {
        AccessHierarchyGrant hierarchyGrant = OlapFactory.eINSTANCE.createAccessHierarchyGrant();
        hierarchyGrant.setHierarchy(hierarchy);
        hierarchyGrant.setHierarchyAccess(HierarchyAccess.CUSTOM);
        hierarchyGrant.setRollupPolicy(RollupPolicy.PARTIAL);
        hierarchyGrant.getMemberGrants().addAll(List.of(grants));

        AccessCubeGrant cubeGrant = OlapFactory.eINSTANCE.createAccessCubeGrant();
        cubeGrant.setCube(cube);
        cubeGrant.setCubeAccess(CubeAccess.ALL);
        cubeGrant.getHierarchyGrants().add(hierarchyGrant);

        AccessCatalogGrant catalogGrant = CommonFactory.eINSTANCE.createAccessCatalogGrant();
        catalogGrant.setCatalogAccess(CatalogAccess.ALL);
        catalogGrant.getCubeGrants().add(cubeGrant);

        AccessRole role = CommonFactory.eINSTANCE.createAccessRole();
        role.setName(name);
        role.getAccessCatalogGrants().add(catalogGrant);
        return role;
    }

    /** A role that grants the whole hierarchy, restricting nothing. */
    private static AccessRole wholeHierarchyRole(String name, ExplicitHierarchy hierarchy, PhysicalCube cube) {
        AccessHierarchyGrant hierarchyGrant = OlapFactory.eINSTANCE.createAccessHierarchyGrant();
        hierarchyGrant.setHierarchy(hierarchy);
        hierarchyGrant.setHierarchyAccess(HierarchyAccess.ALL);

        AccessCubeGrant cubeGrant = OlapFactory.eINSTANCE.createAccessCubeGrant();
        cubeGrant.setCube(cube);
        cubeGrant.setCubeAccess(CubeAccess.ALL);
        cubeGrant.getHierarchyGrants().add(hierarchyGrant);

        AccessCatalogGrant catalogGrant = CommonFactory.eINSTANCE.createAccessCatalogGrant();
        catalogGrant.setCatalogAccess(CatalogAccess.ALL);
        catalogGrant.getCubeGrants().add(cubeGrant);

        AccessRole role = CommonFactory.eINSTANCE.createAccessRole();
        role.setName(name);
        role.getAccessCatalogGrants().add(catalogGrant);
        return role;
    }

    public Schema schema() {
        return databaseSchema;
    }

    /** Four cities in one country, one sale each. */
    public static void insertRows(DataSource dataSource) throws SQLException {
        try (Connection jdbc = dataSource.getConnection()) {
            try (PreparedStatement ps = jdbc
                    .prepareStatement(FixtureSql.quoted(jdbc, "insert into \"GEO\" (\"COUNTRY\", \"CITY\") values (?, ?)"))) {
                for (String[] row : new String[][] { { "DE", "Berlin" }, { "DE", "Kiel" }, { "DE", "Hamburg" },
                        { "DE", "Jena" } }) {
                    ps.setString(1, row[0]);
                    ps.setString(2, row[1]);
                    ps.executeUpdate();
                }
            }
            try (PreparedStatement ps = jdbc
                    .prepareStatement(FixtureSql.quoted(jdbc, "insert into \"SALES\" (\"CITY\", \"SOLD\") values (?, ?)"))) {
                for (Object[] row : new Object[][] { { "Berlin", 10d }, { "Kiel", 5d }, { "Hamburg", 7d },
                        { "Jena", 20d } }) {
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
