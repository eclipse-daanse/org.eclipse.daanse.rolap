/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (c) 2015-2017 Hitachi Vantara..  All rights reserved.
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

import java.util.Map;
import org.eclipse.daanse.olap.access.RoleImpl;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.DataType;
import org.eclipse.daanse.olap.api.catalog.CatalogReader;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.common.ConfigConstants;
import org.eclipse.daanse.olap.common.MapContextConfig;
import org.eclipse.daanse.rolap.common.agg.AggregationManager;
import org.eclipse.daanse.rolap.common.agg.SegmentCacheManager;
import org.eclipse.daanse.rolap.common.catalog.CatalogContentKey;
import org.eclipse.daanse.rolap.common.catalog.RolapCatalogKey;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.star.RolapStarRegistry;
import org.eclipse.daanse.rolap.element.RolapCatalog;
import org.eclipse.daanse.rolap.element.RolapCube;
import org.eclipse.daanse.rolap.mapping.model.access.common.AccessCatalogGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessCubeGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessDimensionGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessHierarchyGrant;
import org.eclipse.daanse.rolap.mapping.model.access.olap.AccessMemberGrant;
import org.eclipse.daanse.rolap.mapping.model.access.common.CatalogAccess;
import org.eclipse.daanse.rolap.mapping.model.access.olap.CubeAccess;
import org.eclipse.daanse.rolap.mapping.model.access.olap.DimensionAccess;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.ExplicitHierarchy;
import org.eclipse.daanse.rolap.mapping.model.access.olap.HierarchyAccess;
import org.eclipse.daanse.rolap.mapping.model.access.olap.MemberAccess;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.RollupPolicy;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.StandardDimension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;


import org.eclipse.daanse.rolap.mapping.model.access.common.CommonFactory;
import org.eclipse.daanse.rolap.mapping.model.access.olap.OlapFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
/**
 * @author Andrey Khayrutdinov
 */
class RolapCatalogTest {
  private RolapCatalog schemaSpy;
  private static RolapStar rlStarMock = mock(RolapStar.class);
  private static AbstractRolapContext contextMock;

    @BeforeEach void beforeEach() {

        schemaSpy = spy(createSchema());
    }

    @AfterEach void afterEach() {
    }

    private RolapCatalog createSchema() {
        RolapCatalogKey key = new RolapCatalogKey(
            new CatalogContentKey("test", "00".repeat(32)), new ConnectionKey(java.util.UUID.randomUUID(), "1", null, null));

        //noinspection deprecation
        //mock rolap connection to eliminate calls for cache loading
        contextMock = mock(AbstractRolapContext.class);
        Connection rolapConnectionMock = mock(Connection.class);
        AggregationManager aggManagerMock = mock(AggregationManager.class);
        SegmentCacheManager scManagerMock = mock(SegmentCacheManager.class);
        Context context = contextMock;
        when(rolapConnectionMock.getContext()).thenReturn(context);
        when(contextMock.getAggregationManager()).thenReturn(aggManagerMock);
        // RolapCatalog reads the three native switches through Context.getConfig();
        // a bare mock answers null there. All three are on by default anyway.
        when(contextMock.getConfig()).thenReturn(new MapContextConfig(() -> Map.of(
                ConfigConstants.ENABLE_NATIVE_CROSS_JOIN, Boolean.TRUE,
                ConfigConstants.ENABLE_NATIVE_TOP_COUNT, Boolean.TRUE,
                ConfigConstants.ENABLE_NATIVE_FILTER, Boolean.TRUE)));
        when(aggManagerMock.getSegmentCacheManager(rolapConnectionMock)).thenReturn(scManagerMock);
        when(aggManagerMock.getSegmentCacheManager()).thenReturn(scManagerMock);
        return new RolapCatalog(key,  rolapConnectionMock, contextMock);
    }


    private RolapCube mockCube(RolapCatalog schema) {
        RolapCube cube = mock(RolapCube.class);
        when(cube.getCatalog()).thenReturn(schema);
        return cube;
    }

    @Test
    void emptyRolapStarRegistryCreatedForTheNewSchema()
        throws Exception {
      RolapCatalog schema = createSchema();
      RolapStarRegistry rolapStarRegistry = schema.getRolapStarRegistry();
        assertThat(rolapStarRegistry).isNotNull();
        assertThat(rolapStarRegistry.getStars().isEmpty()).isTrue();
    }

    @Test
    void getOrCreateStarStarCreatedAndUsed()
        throws Exception {
      //Create the test fact
    	org.eclipse.daanse.cwm.model.cwm.resource.relational.Table table = org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory.eINSTANCE.createTable();
    	table.setName("getFactTable())");
    	
    	org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement sqlWhereExpression = SourceFactory.eINSTANCE.createSqlStatement();
    	sqlWhereExpression.getDialects().add("mysql");
    	sqlWhereExpression.setBody("`TableAlias`.`promotion_id` = 112");
    	
    	org.eclipse.daanse.rolap.mapping.model.database.source.TableSource fact = SourceFactory.eINSTANCE.createTableSource();
    	fact.setTable(table);
    	fact.setAlias("TableAlias");
    	fact.setSqlWhereExpression(sqlWhereExpression);
    	
      List<String> rolapStarKey = RolapUtil.makeRolapStarKey(fact);
      //Expected result star
      RolapStar expectedStar = rlStarMock;
      RolapStarRegistry rolapStarRegistry =
          getStarRegistryLinkedToRolapCatalogSpy(schemaSpy, fact);


      //Test that a new rolap star has created and put to the registry
      RolapStar actualStar = rolapStarRegistry.getOrCreateStar(fact);
        assertThat(actualStar).isSameAs(expectedStar);
        assertThat(rolapStarRegistry.getStars().size()).isEqualTo(1);
        assertThat(rolapStarRegistry.getStar(rolapStarKey)).isEqualTo(expectedStar);
      verify(rolapStarRegistry, times(1)).makeRolapStar(fact);
      //test that no new rolap star has created,
      //but extracted already existing one from the registry
      RolapStar actualStar2 = rolapStarRegistry.getOrCreateStar(fact);
      verify(rolapStarRegistry, times(1)).makeRolapStar(fact);
        assertThat(actualStar2).isSameAs(expectedStar);
        assertThat(rolapStarRegistry.getStars().size()).isEqualTo(1);
        assertThat(rolapStarRegistry.getStar(rolapStarKey)).isEqualTo(expectedStar);
    }

    @Test
    void getStarFromRegistryByStarKey() throws Exception {
      //Create the test fact
    	
    	org.eclipse.daanse.cwm.model.cwm.resource.relational.Table table = org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory.eINSTANCE.createTable();
    	table.setName(getFactTable());
    	
    	org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement sqlWhereExpression = SourceFactory.eINSTANCE.createSqlStatement();
    	sqlWhereExpression.getDialects().add("mysql");
    	sqlWhereExpression.setBody("`TableAlias`.`promotion_id` = 112");

    	org.eclipse.daanse.rolap.mapping.model.database.source.TableSource fact = SourceFactory.eINSTANCE.createTableSource();
    	fact.setTable(table);
    	fact.setAlias("TableAlias");
    	fact.setSqlWhereExpression(sqlWhereExpression);
    
      List<String> rolapStarKey = RolapUtil.makeRolapStarKey(fact);
      //Expected result star
      RolapStarRegistry rolapStarRegistry =
          getStarRegistryLinkedToRolapCatalogSpy(schemaSpy, fact);
      //Put rolap star to the registry
      rolapStarRegistry.getOrCreateStar(fact);

      RolapStar actualStar = rolapStarRegistry.getStar(rolapStarKey);
        assertThat(actualStar).isSameAs(rlStarMock);
    }

    @Test
    void getStarFromRegistryByFactTableName() throws Exception {
      //Create the test fact
    	
    	org.eclipse.daanse.cwm.model.cwm.resource.relational.Table table = org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory.eINSTANCE.createTable();
    	table.setName("getFactTable())");
    	
    	org.eclipse.daanse.rolap.mapping.model.database.source.TableSource fact = SourceFactory.eINSTANCE.createTableSource();
    	fact.setTable(table);
    	fact.setAlias("TableAlias");

      //Expected result star
      RolapStarRegistry rolapStarRegistry =
          getStarRegistryLinkedToRolapCatalogSpy(schemaSpy, fact);
      //Put rolap star to the registry
      RolapStar actualStar = rolapStarRegistry.getOrCreateStar(fact);

        //RolapStar actualStar = schemaSpy.getRolapStarRegistry().getStar(RelationUtil.getAlias(fact));
        assertThat(actualStar).isSameAs(rlStarMock);
    }

    private static RolapStarRegistry getStarRegistryLinkedToRolapCatalogSpy(
        RolapCatalog schemaSpy, org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource fact) throws Exception
    {
      //the rolap star registry is linked to the origin rolap schema,
      //not to the schemaSpy
      //RolapStarRegistry rolapStarRegistry = schemaSpy.getRolapStarRegistry();
      RolapStarRegistry rolapStarRegistry = spy(new RolapStarRegistry(schemaSpy, contextMock));
      //the star mock
      doReturn(rlStarMock).when(rolapStarRegistry).makeRolapStar(fact);
      //Set the schema spy to be linked with the rolap star registry
      //assertTrue(
      //        replaceRolapCatalogLinkedToStarRegistry(
      //        rolapStarRegistry,
      //        schemaSpy),
      //        "For testing purpose object this$0 in the inner class "
      //                + "should be replaced to the rolap schema spy "
      //                + "but this not happend");
      //verify(rolapStarRegistry, times(0)).makeRolapStar(fact);
      return rolapStarRegistry;
    }

     private static boolean replaceRolapCatalogLinkedToStarRegistry(
         RolapStarRegistry innerClass,
         RolapCatalog sSpy) throws Exception
     {
       Field field = innerClass.getClass().getDeclaredField("this$0");
       if (field != null) {
         field.setAccessible(true);
         field.set(innerClass, sSpy);
         RolapCatalog outerMocked = (RolapCatalog) field.get(innerClass);
         return outerMocked == sSpy;
       }
       return false;
      }

    private static String getFactTableWithSQLFilter() {
      String fact =
          "<Table name=\"sales_fact_1997\" alias=\"TableAlias\">\n"
          + " <SQL dialect=\"mysql\">\n"
          + "     `TableAlias`.`promotion_id` = 112\n"
          + " </SQL>\n"
          + "</Table>";
      return fact;
    }

    private static String getFactTable() {
      String fact =
          "<Table name=\"sales_fact_1997\" alias=\"TableAlias\"/>";
      return fact;
    }



    private static  <N> Answer<List<N>> setupDummyListAnswer(N... values) {
        final List<N> someList = new LinkedList<>(Arrays.asList(values));

        Answer<List<N>> answer = new Answer<>() {
            @Override
              public List<N> answer(InvocationOnMock invocation) throws Throwable {
                return someList;
            }
        };
        return answer;
    }

    private void assertDaanseException(
        Exception expected,
        Exception actual)
    {
        assertThat(actual.getMessage()).isEqualTo(expected.getMessage());
    }
}
