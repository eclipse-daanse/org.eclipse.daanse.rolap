/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2001-2005 Julian Hyde
 * Copyright (C) 2005-2017 Hitachi Vantara and others
 * All Rights Reserved.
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

package org.eclipse.daanse.rolap.common;

import org.eclipse.daanse.olap.cache.CachePolicy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;

import javax.sql.DataSource;

import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.relational.RelationalContext;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.common.ExecutionConfig;
import org.eclipse.daanse.rolap.element.RolapCatalog;
import org.eclipse.daanse.rolap.element.RolapCube;
import org.eclipse.daanse.rolap.element.RolapCubeDimension;
import org.eclipse.daanse.rolap.element.RolapCubeHierarchy;
import org.eclipse.daanse.rolap.element.RolapHierarchy;
import org.eclipse.daanse.rolap.element.RolapVirtualCube;
import org.junit.jupiter.api.Test;

class RolapCubeHierarchyTest {

  @Test
  void initNoFactCube() {
    RolapCubeDimension cubeDimension = mock(RolapCubeDimension.class);
    RolapCube cubeDimension_cube = mock(RolapVirtualCube.class);
    String cubeDimension_uniqueName = "TheDimUniqueName";
    String dimName = "DimName";
    RolapCatalog cubeDimension_schema = mock(RolapCatalog.class);
    Connection cubeDimension_schema_connection =
        mock(Connection.class);
    DataSource cubeDimension_schema_connection_DS = mock(DataSource.class);
    CatalogReader schemaReader = mock(CatalogReader.class);
    RelationalContext<?> context = mock(RelationalContext.class);
    // RolapCubeHierarchy reads enableRolapCubeMemberCache through getConfig();
    // the defaults are what this test wants. (The previous stub named
    // memoryMonitor, which this path never reads.)
    doReturn(ExecutionConfig.DEFAULTS).when(context).getConfig();
    doReturn(context).when(schemaReader).getContext();


    org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDim = null;

    RolapHierarchy rolapHierarchy = mock(RolapHierarchy.class);
    Hierarchy rolapHierarchy_hierarchy = null;
    String rolapHierarchy_uniqueName = "TheDimUniqueName";
    List<? extends Level> rolapHierarchy_levels = new ArrayList<>();

    String subName = null;

    int ordinal = 0;

    RolapCube factCube = null;

    doReturn(cubeDimension_cube).when(cubeDimension).getCube();
    doReturn(new org.eclipse.daanse.olap.cache.CachePolicy(true, true, true, java.util.OptionalInt.empty()))
        .when(cubeDimension_cube).getCachePolicy();
    doReturn(dimName).when(cubeDimension).getName();
    doReturn(cubeDimension_schema).when(cubeDimension).getCatalog();
    doReturn(schemaReader).when(cubeDimension_schema)
    .getCatalogReaderWithDefaultRole();
    doReturn(cubeDimension_schema_connection).when(cubeDimension_schema)
      .getInternalConnection();
    // RolapCubeHierarchy reads enableRolapCubeMemberCache off the internal
    // connection's context, not off the catalog reader's.
    doReturn(context).when(cubeDimension_schema_connection).getContext();
    doReturn(cubeDimension_schema_connection_DS).when(context).getDataSource();
    doReturn(cubeDimension_uniqueName).when(cubeDimension).getUniqueName();
    doReturn(rolapHierarchy_hierarchy).when(rolapHierarchy).getHierarchy();
    doReturn(rolapHierarchy_levels).when(rolapHierarchy).getLevels();
    doReturn(rolapHierarchy_uniqueName).when(rolapHierarchy).getUniqueName();

    RolapCubeHierarchy rch = new RolapCubeHierarchy(
        cubeDimension, cubeDim, rolapHierarchy, subName, ordinal, factCube);
      assertThat(rch.isUsingCubeFact()).as("If factCube is null").isTrue();

    rch = new RolapCubeHierarchy(
        cubeDimension, cubeDim, rolapHierarchy, subName, ordinal);
      assertThat(rch.isUsingCubeFact()).as("If factCube is not specified").isTrue();
  }

  @Test
  void initFactCubeNoFactTable() {
    RolapCubeDimension cubeDimension = mock(RolapCubeDimension.class);
    RolapCube cubeDimension_cube = mock(RolapVirtualCube.class);
    String cubeDimension_uniqueName = "TheDimUniqueName";
    String dimName = "DimName";
    RolapCatalog cubeDimension_schema = mock(RolapCatalog.class);
    Connection cubeDimension_schema_connection =
        mock(Connection.class);
    DataSource cubeDimension_schema_connection_DS = mock(DataSource.class);
    CatalogReader schemaReader = mock(CatalogReader.class);
    RelationalContext<?> context = mock(RelationalContext.class);
    // RolapCubeHierarchy reads enableRolapCubeMemberCache through getConfig();
    // the defaults are what this test wants. (The previous stub named
    // memoryMonitor, which this path never reads.)
    doReturn(ExecutionConfig.DEFAULTS).when(context).getConfig();
    doReturn(context).when(schemaReader).getContext();


    org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDim = null;

    RolapHierarchy rolapHierarchy = mock(RolapHierarchy.class);
    Hierarchy rolapHierarchy_hierarchy = null;
    String rolapHierarchy_uniqueName = "TheDimUniqueName";
    List<? extends Level> rolapHierarchy_levels = new ArrayList<>();

    String subName = null;

    int ordinal = 0;

    RolapCube factCube = mock(RolapCube.class);
    RolapCube factCube_Fact = null;

    doReturn(cubeDimension_cube).when(cubeDimension).getCube();
    doReturn(new org.eclipse.daanse.olap.cache.CachePolicy(true, true, true, java.util.OptionalInt.empty()))
        .when(cubeDimension_cube).getCachePolicy();
    doReturn(dimName).when(cubeDimension).getName();
    doReturn(cubeDimension_schema).when(cubeDimension).getCatalog();
    doReturn(cubeDimension_schema_connection).when(cubeDimension_schema)
      .getInternalConnection();
    // RolapCubeHierarchy reads enableRolapCubeMemberCache off the internal
    // connection's context, not off the catalog reader's.
    doReturn(context).when(cubeDimension_schema_connection).getContext();
    doReturn(schemaReader).when(cubeDimension_schema)
    .getCatalogReaderWithDefaultRole();
    doReturn(cubeDimension_schema_connection_DS).when(context).getDataSource();
    doReturn(cubeDimension_uniqueName).when(cubeDimension).getUniqueName();
    doReturn(rolapHierarchy_hierarchy).when(rolapHierarchy).getHierarchy();
    doReturn(rolapHierarchy_levels).when(rolapHierarchy).getLevels();
    doReturn(rolapHierarchy_uniqueName).when(rolapHierarchy).getUniqueName();
    doReturn(factCube_Fact).when(factCube).getFact();

    RolapCubeHierarchy rch = new RolapCubeHierarchy(
        cubeDimension, cubeDim, rolapHierarchy, subName, ordinal, factCube);
      assertThat(rch.isUsingCubeFact()).isTrue();
  }

  @Test
  void initFactCubeFactTableDiffers() {
    RolapCubeDimension cubeDimension = mock(RolapCubeDimension.class);
    RolapCube cubeDimension_cube = mock(RolapVirtualCube.class);
    String cubeDimension_uniqueName = "TheDimUniqueName";
    RolapCatalog cubeDimension_schema = mock(RolapCatalog.class);
    Connection cubeDimension_schema_connection =
        mock(Connection.class);
    DataSource cubeDimension_schema_connection_DS = mock(DataSource.class);

    org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDim = null;

    RolapHierarchy rolapHierarchy = mock(RolapHierarchy.class);
    Hierarchy rolapHierarchy_hierarchy = null;
    String rolapHierarchy_uniqueName = "TheDimUniqueName";
    String dimName = "DimName";
    List<? extends Level> rolapHierarchy_levels = new ArrayList<>();
    org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource rolapHierarchy_relation = mock(org.eclipse.daanse.rolap.mapping.model.database.source.TableSource.class);
    CatalogReader schemaReader = mock(CatalogReader.class);
    RelationalContext<?> context = mock(RelationalContext.class);
    // RolapCubeHierarchy reads enableRolapCubeMemberCache through getConfig();
    // the defaults are what this test wants. (The previous stub named
    // memoryMonitor, which this path never reads.)
    doReturn(ExecutionConfig.DEFAULTS).when(context).getConfig();
    doReturn(context).when(schemaReader).getContext();

    String subName = null;

    int ordinal = 0;

    RolapCube factCube = mock(RolapCube.class);
    org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource factCube_Fact = mock(org.eclipse.daanse.rolap.mapping.model.database.source.TableSource.class);
    boolean factCube_Fact_equals = false;
    org.eclipse.daanse.cwm.model.cwm.resource.relational.Table hierarchyTable = mock(org.eclipse.daanse.cwm.model.cwm.resource.relational.Table.class);
    doReturn("HierarchyTable").when(hierarchyTable).getName();
    doReturn(hierarchyTable).when((org.eclipse.daanse.rolap.mapping.model.database.source.TableSource) rolapHierarchy_relation).getTable();
    org.eclipse.daanse.cwm.model.cwm.resource.relational.Table factTable = mock(org.eclipse.daanse.cwm.model.cwm.resource.relational.Table.class);
    doReturn("FactTable").when(factTable).getName();
    doReturn(factTable).when((org.eclipse.daanse.rolap.mapping.model.database.source.TableSource) factCube_Fact).getTable();

      // check
      assertThat(factCube_Fact.equals(rolapHierarchy_relation)).isEqualTo(factCube_Fact_equals);
      assertThat(rolapHierarchy_relation.equals(factCube_Fact)).isEqualTo(factCube_Fact_equals);

    doReturn(cubeDimension_cube).when(cubeDimension).getCube();
    doReturn(new org.eclipse.daanse.olap.cache.CachePolicy(true, true, true, java.util.OptionalInt.empty()))
        .when(cubeDimension_cube).getCachePolicy();
    doReturn(dimName).when(cubeDimension).getName();
    doReturn(cubeDimension_schema).when(cubeDimension).getCatalog();
    doReturn(cubeDimension_schema_connection).when(cubeDimension_schema)
      .getInternalConnection();
    // RolapCubeHierarchy reads enableRolapCubeMemberCache off the internal
    // connection's context, not off the catalog reader's.
    doReturn(context).when(cubeDimension_schema_connection).getContext();
    doReturn(schemaReader).when(cubeDimension_schema)
    .getCatalogReaderWithDefaultRole();
    doReturn(cubeDimension_schema_connection_DS).when(context).getDataSource();
    doReturn(cubeDimension_uniqueName).when(cubeDimension).getUniqueName();
    doReturn(rolapHierarchy_hierarchy).when(rolapHierarchy).getHierarchy();
    doReturn(rolapHierarchy_levels).when(rolapHierarchy).getLevels();
    doReturn(rolapHierarchy_uniqueName).when(rolapHierarchy).getUniqueName();
    // the cube hierarchy compares the hierarchy's described relation with the described fact of its cube
    doReturn(org.eclipse.daanse.rolap.common.sqlbuild.DescribedForTests.of(rolapHierarchy_relation))
        .when(rolapHierarchy).getDescribedRelation();
    doReturn(factCube_Fact).when(factCube).getFact();
    doReturn(cubeDimension_schema).when(factCube).getCatalog();
    doReturn(org.eclipse.daanse.rolap.common.sqlbuild.DescribedForTests.of(factCube_Fact))
        .when(cubeDimension_schema).describe(factCube_Fact);

    RolapCubeHierarchy rch = new RolapCubeHierarchy(
        cubeDimension, cubeDim, rolapHierarchy, subName, ordinal, factCube);
      assertThat(rch.isUsingCubeFact()).isFalse();
  }

  @Test
  void initFactCubeFactTableEquals() {
    RolapCubeDimension cubeDimension = mock(RolapCubeDimension.class);
    RolapCube cubeDimension_cube = mock(RolapVirtualCube.class);
    String cubeDimension_uniqueName = "TheDimUniqueName";
    String dimName = "DimName";
    RolapCatalog cubeDimension_schema = mock(RolapCatalog.class);
    Connection cubeDimension_schema_connection =
        mock(Connection.class);
    DataSource cubeDimension_schema_connection_DS = mock(DataSource.class);
    CatalogReader schemaReader = mock(CatalogReader.class);
    RelationalContext<?> context = mock(RelationalContext.class);
    // RolapCubeHierarchy reads enableRolapCubeMemberCache through getConfig();
    // the defaults are what this test wants. (The previous stub named
    // memoryMonitor, which this path never reads.)
    doReturn(ExecutionConfig.DEFAULTS).when(context).getConfig();
    doReturn(context).when(schemaReader).getContext();

    org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionConnector cubeDim = null;

    RolapHierarchy rolapHierarchy = mock(RolapHierarchy.class);
    Hierarchy rolapHierarchy_hierarchy = null;
    String rolapHierarchy_uniqueName = "TheDimUniqueName";
    List<? extends Level> rolapHierarchy_levels = new ArrayList<>();
    org.eclipse.daanse.rolap.mapping.model.database.source.TableSource rolapHierarchy_relation = mock(org.eclipse.daanse.rolap.mapping.model.database.source.TableSource.class);
    org.eclipse.daanse.cwm.model.cwm.resource.relational.Table table = mock(org.eclipse.daanse.cwm.model.cwm.resource.relational.Table.class);
    doReturn("TableName").when(table).getName();
    doReturn(table).when(rolapHierarchy_relation).getTable();
    String subName = null;

    int ordinal = 0;

    RolapCube factCube = mock(RolapCube.class);
    org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource factCube_Fact = rolapHierarchy_relation;
    boolean factCube_Fact_equals = true;

      // check
      assertThat(factCube_Fact.equals(rolapHierarchy_relation)).isEqualTo(factCube_Fact_equals);
      assertThat(rolapHierarchy_relation.equals(factCube_Fact)).isEqualTo(factCube_Fact_equals);

    doReturn(cubeDimension_cube).when(cubeDimension).getCube();
    doReturn(new org.eclipse.daanse.olap.cache.CachePolicy(true, true, true, java.util.OptionalInt.empty()))
        .when(cubeDimension_cube).getCachePolicy();
    doReturn(dimName).when(cubeDimension).getName();
    doReturn(cubeDimension_schema).when(cubeDimension).getCatalog();
    doReturn(cubeDimension_schema_connection).when(cubeDimension_schema)
      .getInternalConnection();
    // RolapCubeHierarchy reads enableRolapCubeMemberCache off the internal
    // connection's context, not off the catalog reader's.
    doReturn(context).when(cubeDimension_schema_connection).getContext();
    doReturn(schemaReader).when(cubeDimension_schema)
    .getCatalogReaderWithDefaultRole();
    doReturn(cubeDimension_schema_connection_DS).when(context).getDataSource();
    doReturn(cubeDimension_uniqueName).when(cubeDimension).getUniqueName();
    doReturn(rolapHierarchy_hierarchy).when(rolapHierarchy).getHierarchy();
    doReturn(rolapHierarchy_levels).when(rolapHierarchy).getLevels();
    doReturn(rolapHierarchy_uniqueName).when(rolapHierarchy).getUniqueName();
    // the cube hierarchy compares the hierarchy's described relation with the described fact of its cube
    doReturn(org.eclipse.daanse.rolap.common.sqlbuild.DescribedForTests.of(rolapHierarchy_relation))
        .when(rolapHierarchy).getDescribedRelation();
    doReturn(factCube_Fact).when(factCube).getFact();
    doReturn(cubeDimension_schema).when(factCube).getCatalog();
    doReturn(org.eclipse.daanse.rolap.common.sqlbuild.DescribedForTests.of(factCube_Fact))
        .when(cubeDimension_schema).describe(factCube_Fact);

    RolapCubeHierarchy rch = new RolapCubeHierarchy(
        cubeDimension, cubeDim, rolapHierarchy, subName, ordinal, factCube);
      assertThat(rch.isUsingCubeFact()).isTrue();
  }

}
