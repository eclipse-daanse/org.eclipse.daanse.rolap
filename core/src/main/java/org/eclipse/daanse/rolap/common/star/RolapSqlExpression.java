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
import org.eclipse.daanse.rolap.mapping.model.database.relational.ExpressionColumn;

public class RolapSqlExpression implements SqlExpression{
	private List<SqlStatement> sqls;
    private SortingDirection sortingDirection;
    
    public RolapSqlExpression() {
    }
    public RolapSqlExpression(ExpressionColumn scm) {
        this(scm, SortingDirection.ASC);
    }
    
    public RolapSqlExpression(ExpressionColumn scm, SortingDirection sortingDirection) {
        if (scm.getSqls() != null) {
            this.sqls = scm.getSqls().stream().map(ex -> (SqlStatement)RolapSqlStatement.builder().withDialects(ex.getDialects()).withSql(ex.getBody()).build()).toList();
            this.sortingDirection = sortingDirection;
        }
        else {
            sqls = List.of();
        }
        
    }

    /** An expression as the description writes it: one statement per set of dialects. */
    public RolapSqlExpression(List<org.eclipse.daanse.olap.metadata.relational.SqlStatement> statements,
            SortingDirection sortingDirection) {
        this.sqls = statements.stream().map(ex -> (SqlStatement) RolapSqlStatement.builder()
                .withDialects(ex.dialects()).withSql(ex.sql()).build()).toList();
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
