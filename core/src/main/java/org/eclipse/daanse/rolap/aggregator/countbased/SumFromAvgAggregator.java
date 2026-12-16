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
*   SmartCity Jena - initial
*/
package org.eclipse.daanse.rolap.aggregator.countbased;

import org.eclipse.daanse.sql.statement.api.Expressions;
import org.eclipse.daanse.sql.statement.api.expression.ArithmeticOperator;
import org.eclipse.daanse.sql.statement.api.expression.SqlExpression;

/**
 * This is an aggregator used for aggregate tables implementing the sum
 * aggregator. It uses the aggregate table fact_count column and an average
 * measure to create the query used to generate a sum:
 *
 *
 * sum == sum(column_avg * factcount)
 *
 *
 * If the fact table has both a sum and average over the same column and the
 * aggregate table only has an average and fact count column, then the sum
 * aggregator can be generated using this aggregator.
 */
public class SumFromAvgAggregator extends AbstractFactCountBasedAggregator {

    public SumFromAvgAggregator(String factCountExpr,
            SqlExpression factCountNode) {
        super("SumFromAvg", factCountExpr, factCountNode);
    }

    @Override
    public StringBuilder getExpression(CharSequence operand) {
        StringBuilder buf = new StringBuilder(64);
        buf.append("sum(");
        buf.append(operand);
        buf.append(" * ");
        buf.append(factCountExpr);
        buf.append(')');
        return buf;
    }

    @Override
    public SqlExpression toNode(
            SqlExpression inner) {
        SqlExpression operand = nodeOperand(inner);
        // sum(<operand> * <factCount>) — the multiply is non-parenthesized (inside sum(...))
        return Expressions.aggregate("sum",
            Expressions.infix(
                operand,
                ArithmeticOperator.MULTIPLY,
                factCountNode));
    }

    @Override
    public boolean alwaysRequiresFactColumn() {
        return true;
    }

    @Override
    public String getScalarExpression(String operand) {
        return new StringBuilder(64).append('(').append(operand).append(") * (").append(factCountExpr).append(')')
                .toString();
    }

    @Override
    public SqlExpression getScalarNode(
            SqlExpression operand) {
        // (<operand>) * (<factCount>) — each side individually parenthesized (empty-name Function renders
        // exactly "(x)"), joined by a NON-parenthesized infix "*".
        return Expressions.infix(
            Expressions.function("", operand),
            ArithmeticOperator.MULTIPLY,
            Expressions.function("", factCountNode));
    }
}