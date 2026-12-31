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

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.olap.api.Context;
import org.eclipse.daanse.olap.api.connection.Connection;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.rolap.common.catalog.SqlCatalog;
import java.util.List;
import org.eclipse.daanse.olap.metadata.relational.DatabaseSchemaDef;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.mapping.instance.emf.complex.foodmart.FoodmartTestInstance;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement;
import org.eclipse.daanse.rolap.testkit.junit.api.RolapContextTest;
import org.junit.jupiter.api.Test;
import org.eclipse.daanse.rolap.api.relational.RelationalContext;
import org.eclipse.daanse.rolap.common.RolapStatisticsCache;

/**
 * Unit test for {@link RolapStar}.
 *
 * @author pedrovale
 */
@RolapContextTest(FoodmartTestInstance.class)
class RolapStarTest {

    static class RolapStarForTests extends RolapStar {
        /** Over the described fact, as the binder builds a star. */
        public RolapStarForTests(
            final SqlCatalog schema,
            final Context<?> context,
            final RelationalSource described)
        {
            super(schema, context, described, new RolapStatisticsCache(schema,
                RelationalContext.of(context)));
        }

        public RelationalSource cloneRelationForTests(
            RelationalSource rel,
            String possibleName)
        {
            return cloneRelation(rel, possibleName);
        }
    }

    /** The star of a cube of either tree, read through the SQL family's binding. */
    RolapStar getRolapStar(Connection con, String starName) {
        return Star.of(
            con.getCatalog().lookupCube(starName).orElseThrow()).star();
    }

    RolapStarForTests getStar(Connection connection, String starName) {
        RolapStar rs =  getRolapStar(connection, starName);

        // the star's own described fact
        return new RolapStarForTests(
            rs.getCatalog(),
            rs.getContext(),
            rs.getFactTable().getDescribedRelation());
    }

    /**
     * Tests that given a described table with a filter, cloneRelation
     * respects the existing filters.
     */
    @Test
    void testCloneRelationWithFilteredTable(Context<?> context) {
      RolapStarForTests rs = getStar(context.getConnectionWithDefaultRole(), "sales");
      RelationalSource.Table original =
          new RelationalSource.Table("Alias",
              new TableDef("TestTable",
                  new DatabaseSchemaDef("Sechema"),
                  TableDef.Kind.TABLE, null),
              new org.eclipse.daanse.olap.metadata.relational.SqlStatement(List.of("generic"),
                  "Alias.clicked = 'true'"),
              List.of());

      // the star clones the relation as the description has it
      RelationalSource.Table cloned = (RelationalSource.Table) rs.cloneRelationForTests(
          original,
          "NewAlias");

      assertEquals("NewAlias", cloned.givenAlias());
      assertEquals("TestTable", cloned.table().name());
      assertNotNull(cloned.where());
      assertEquals("NewAlias.clicked = 'true'", cloned.where().sql());
  }

}
