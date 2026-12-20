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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.olap.metadata.relational.InlineTableDef;
import org.eclipse.daanse.olap.metadata.relational.RelationalSource;
import org.eclipse.daanse.olap.metadata.relational.TableDef;
import org.eclipse.daanse.rolap.mapping.model.database.source.SqlStatement;
import org.junit.jupiter.api.Test;

class RolapUtilTest {

  private static final String FILTER_QUERY =
      "`TableAlias`.`promotion_id` = 112";
  private static final String FILTER_DIALECT = "mysql";
  private static final String TABLE_ALIAS = "TableAlias";
  private static final String RELATION_ALIAS = "RelationAlias";
  private static final String FACT_NAME = "order_fact";

  private static RelationalSource.Table fact(
      org.eclipse.daanse.olap.metadata.relational.SqlStatement where) {
    return new RelationalSource.Table(TABLE_ALIAS,
        new TableDef("getFactTable())", null,
            TableDef.Kind.TABLE, null),
        where, List.of());
  }

  @Test
  void makeRolapStarKeyFactTableWithSQLFilter() {
    List<String> key = RolapUtil.makeRolapStarKey(
        fact(new org.eclipse.daanse.olap.metadata.relational.SqlStatement(List.of(FILTER_DIALECT), FILTER_QUERY)));
    assertThat(key).containsExactly(TABLE_ALIAS, FILTER_DIALECT, FILTER_QUERY);
  }

  @Test
  void makeRolapStarKeyFactTableWithEmptyFilter() {
    List<String> key = RolapUtil.makeRolapStarKey(
        fact(new org.eclipse.daanse.olap.metadata.relational.SqlStatement(List.of(FILTER_DIALECT), null)));
    assertThat(key).containsExactly(TABLE_ALIAS);
  }

  @Test
  void makeRolapStarKeyFactTableWithoutSQLFilter() {
    assertThat(RolapUtil.makeRolapStarKey(fact(null))).containsExactly(TABLE_ALIAS);
  }

  @Test
  void makeRolapStarKeyFactRelation() {
    RelationalSource inline =
        new RelationalSource.Inline(RELATION_ALIAS,
            new InlineTableDef(
                new TableDef("inline", null,
                    TableDef.Kind.TABLE, null), List.of()));
    assertThat(RolapUtil.makeRolapStarKey(inline)).containsExactly(RELATION_ALIAS);
  }

}
