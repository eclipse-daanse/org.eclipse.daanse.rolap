/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (c) 2002-2018 Hitachi Vantara..  All rights reserved.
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.element.RolapCatalog;
import org.eclipse.daanse.rolap.element.RolapCube;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.rolap.mapping.model.database.source.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;
/**
 * Unit test for {@link RolapStar}.
 *
 * @author pedrovale
 */
@RolapContextTest(FoodmartTestInstance.class)
class RolapStarTest {

    static class RolapStarForTests extends RolapStar {
        public RolapStarForTests(
            final org.eclipse.daanse.rolap.common.catalog.SqlCatalog schema,
            final Context<?> context,
            final RelationalSource fact)
        {
            super(schema, context, fact);
        }

        /** Over the described fact, as the binder builds a star of the bound tree (no mapping key). */
        public RolapStarForTests(
            final org.eclipse.daanse.rolap.common.catalog.SqlCatalog schema,
            final Context<?> context,
            final org.eclipse.daanse.olap.metadata.relational.RelationalSource described)
        {
            super(schema, context, null, described);
        }

        public org.eclipse.daanse.olap.metadata.relational.RelationalSource cloneRelationForTests(
            org.eclipse.daanse.olap.metadata.relational.RelationalSource rel,
            String possibleName)
        {
            return cloneRelation(rel, possibleName);
        }
    }

    /** The star of a cube of either tree, read through the SQL family's binding. */
    RolapStar getRolapStar(Connection con, String starName) {
        return org.eclipse.daanse.rolap.common.binding.Star.of(
            con.getCatalog().lookupCube(starName).orElseThrow()).star();
    }

    RolapStarForTests getStar(Connection connection, String starName) {
        RolapStar rs =  getRolapStar(connection, starName);

        // the star's own described fact: a star of the bound tree has no mapping key (getFactSource() is null)
        return new RolapStarForTests(
            rs.getCatalog(),
            rs.getContext(),
            rs.getFactTable().getDescribedRelation());
    }

    /**
     * Tests that given a {@link MappingTableQuery}, cloneRelation
     * respects the existing filters.
     */
    @Test
    void testCloneRelationWithFilteredTable(Context<?> context) {
      RolapStarForTests rs = getStar(context.getConnectionWithDefaultRole(), "sales");
      Schema ds = org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory.eINSTANCE.createSchema();
      ds.setName("Sechema");
      Table pt = org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory.eINSTANCE.createTable();
      pt.setName("TestTable");
      ds.getOwnedElement().add(pt);
      SqlStatement ss = SourceFactory.eINSTANCE.createSqlStatement();
      ss.setBody("Alias.clicked = 'true'");
      ss.getDialects().add("generic");
      TableSource original = SourceFactory.eINSTANCE.createTableSource();
      original.setTable(pt);
      original.setAlias("Alias");
      original.setSqlWhereExpression(ss);


      // the star clones the relation as the description has it
      org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table cloned = (org.eclipse.daanse.olap.metadata.relational.RelationalSource.Table) rs.cloneRelationForTests(
          rs.getCatalog().describe(original),
          "NewAlias");

      assertEquals("NewAlias", cloned.givenAlias());
      assertEquals("TestTable", cloned.table().name());
      assertNotNull(cloned.where());
      assertEquals("NewAlias.clicked = 'true'", cloned.where().sql());
  }

}
