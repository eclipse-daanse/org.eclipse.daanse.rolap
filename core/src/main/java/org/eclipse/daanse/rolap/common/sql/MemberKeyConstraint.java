/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (c) 2002-2017 Hitachi Vantara..  All rights reserved.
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
package org.eclipse.daanse.rolap.common.sql;

import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.Cube;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.eclipse.daanse.sql.model.type.Datatype;
import org.eclipse.daanse.sql.statement.api.Expressions;
import org.eclipse.daanse.sql.statement.api.Predicates;
import org.eclipse.daanse.sql.statement.api.expression.ComparisonOperator;
import org.eclipse.daanse.sql.statement.api.expression.Predicate;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.sql.SqlExpression;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.olap.util.Pair;
import org.eclipse.daanse.rolap.common.aggmatcher.AggStar;
import org.eclipse.daanse.rolap.common.sqlbuild.JoinPlanner;

/**
 * Restricts the SQL result set to members where particular columns have
 * particular values.
 *
 * @version $Id$
 */
public class MemberKeyConstraint
    implements TupleConstraint
{
    private final Pair<List<SqlExpression>, List<Comparable>> cacheKey;
    private final List<SqlExpression> columnList;
    private final List<Datatype> datatypeList;
    private final List<Comparable> valueList;

    public MemberKeyConstraint(
        List<SqlExpression> columnList,
        List<Datatype> datatypeList,
        List<Comparable> valueList)
    {
        this.columnList = columnList;
        this.datatypeList = datatypeList;
        this.valueList = valueList;
        cacheKey = Pair.of(columnList, valueList);
    }

    @Override
	public MemberChildrenConstraint getMemberChildrenConstraint(
        Member parent)
    {
        return null;
    }

    @Override
	public String toString() {
        return "MemberKeyConstraint";
    }


    @Override
	public Object getCacheKey() {
        return cacheKey;
    }

    @Override
	public Evaluator getEvaluator() {
        return null;
    }

    @Override
    public boolean supportsAggTables() {
        return true;
    }

    /**
     * The generic-builder counterpart of {@code addConstraint}: each {@code column = value} (or
     * {@code IS NULL}) as a builder {@code WHERE} predicate, with no fact join (a dimension-only key
     * restriction). Mirrors {@code LevelConstraintGenerator.constrainKeyValue}.
     */
    @Override
    public ContributionResult toContribution(Cube baseCube, AggStar aggStar) {
        List<Predicate> predicates =
            new ArrayList<>();
        for (int i = 0; i < columnList.size(); i++) {
            org.eclipse.daanse.sql.statement.api.expression.SqlExpression col =
                JoinPlanner.expressionFor(columnList.get(i));
            Comparable value = valueList.get(i);
            if (value == Util.sqlNullValue) {
                predicates.add(Predicates.isNull(col));
            } else {
                predicates.add(Predicates.comparison(col,
                    ComparisonOperator.EQ,
                    Expressions.literal(value, datatypeList.get(i))));
            }
        }
        if (predicates.isEmpty()) {
            // No key columns to constrain — fall back rather than build unconstrained authoritatively.
            return ContributionResult.unsupported("member-key constraint without key columns");
        }
        Predicate where = (predicates.size() == 1)
            ? predicates.get(0)
            : Predicates.and(predicates);
        return ContributionResult.of(new ConstraintContribution(Optional.of(where), List.of()));
    }
}
