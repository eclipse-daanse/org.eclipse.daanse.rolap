/*
 * Copyright (c) 2025 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *   SmartCity Jena, Stefan Bischof - initial
 *
 */
package org.eclipse.daanse.rolap.common.star;

import java.util.List;

import org.eclipse.daanse.olap.api.SqlStatement;
import org.eclipse.daanse.olap.api.sql.SortingDirection;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.rolap.common.RolapSqlStatement;

public class RolapSqlExpression implements SqlExpression{
	private List<SqlStatement> sqls;
    private SortingDirection sortingDirection;
    
    public RolapSqlExpression() {
    }
    
    /**
     * An expression as the description writes it: one statement per set of dialects. A statement that names none is
     * written for all and is the generic variant the renderer falls back to.
     */
    public RolapSqlExpression(List<org.eclipse.daanse.olap.metadata.relational.SqlStatement> statements,
            SortingDirection sortingDirection) {
        this.sqls = statements.stream().map(ex -> (SqlStatement) RolapSqlStatement.builder()
                .withDialects(ex.dialects().isEmpty()
                        ? List.of(org.eclipse.daanse.olap.metadata.relational.SqlStatement.GENERIC) : ex.dialects())
                .withSql(ex.sql()).build()).toList();
        this.sortingDirection = sortingDirection;
    }

    public List<SqlStatement> getSqls() {
        return sqls;
    }

    @Override
    public SortingDirection getSortingDirection() {
        return sortingDirection;
    }

    public void setSortingDirection(SortingDirection sortingDirection) {
        this.sortingDirection = sortingDirection;
    }
}
