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
 *   SmartCity Jena - initial
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.common.evaluator;

import java.util.List;

import org.eclipse.daanse.olap.api.calc.tuple.TupleList;
import org.eclipse.daanse.olap.api.element.Measure;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.olap.evaluator.EvaluatorRoot;
import org.eclipse.daanse.rolap.common.agg.CompoundPredicateInfo;
import org.eclipse.daanse.rolap.common.constraint.SlicerAnalyzer;

/**
 * The relational evaluator: {@link EvaluatorImpl} with the answers only the
 * relational provider can give (slicer analysis, the compound predicate).
 */
public class RolapEvaluator extends EvaluatorImpl {

    public RolapEvaluator(EvaluatorRoot root) {
        super(root);
    }

    protected RolapEvaluator(EvaluatorRoot root, RolapEvaluator parent, List<List<Member>> aggregationList) {
        super(root, parent, aggregationList);
    }

    @Override
    protected RolapEvaluator pushClone(List<List<Member>> aggregationList) {
        return new RolapEvaluator(getRoot(), this, aggregationList);
    }

    // getCube(), getMeasureCube() and getContext(hierarchy) answer the api elements (EvaluatorImpl): the SQL side
    // reads what it needs of them through Star.of

    @Override
    protected boolean isDisjointSlicerTuple(TupleList tuples) {
        return SlicerAnalyzer.isDisjointTuple(tuples);
    }

    @Override
    protected boolean hasMultipleLevelSlicer() {
        return SlicerAnalyzer.hasMultipleLevelSlicer(this);
    }

    @Override
    protected Object describeSlicer(TupleList tuples, Measure measure) {
        return new CompoundPredicateInfo(tuples, measure, this);
    }

}
