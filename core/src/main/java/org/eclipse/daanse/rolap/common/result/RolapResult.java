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
package org.eclipse.daanse.rolap.common.result;

import org.eclipse.daanse.rolap.common.binding.Star;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

import org.eclipse.daanse.olap.api.access.HierarchyAccess;
import org.eclipse.daanse.olap.api.agg.OlapAggregationManager;
import org.eclipse.daanse.olap.api.calc.Calc;
import org.eclipse.daanse.olap.api.calc.tuple.TupleList;
import org.eclipse.daanse.olap.api.element.Cube;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.execution.Execution;
import org.eclipse.daanse.olap.api.formatter.CellFormatter;
import org.eclipse.daanse.olap.api.query.component.Expression;
import org.eclipse.daanse.olap.api.result.Cell;
import org.eclipse.daanse.olap.api.result.CellReader;
import org.eclipse.daanse.olap.cellformatter.UserDefinedCellFormatter;
import org.eclipse.daanse.olap.core.AbstractBasicContext;
import org.eclipse.daanse.olap.evaluator.CalculableMember;
import org.eclipse.daanse.olap.evaluator.EvaluatorImpl;
import org.eclipse.daanse.olap.format.FormatterCreateContext;
import org.eclipse.daanse.olap.format.FormatterFactory;
import org.eclipse.daanse.olap.result.CellInfo;
import org.eclipse.daanse.olap.result.ResultEvaluatorRoot;
import org.eclipse.daanse.olap.result.ResultImpl;
import org.eclipse.daanse.olap.runtime.RuntimeLimitedMember;
import org.eclipse.daanse.olap.runtime.RuntimeMeasure;
import org.eclipse.daanse.olap.runtime.RuntimeMember;
import org.eclipse.daanse.olap.runtime.RuntimeSubcubeRollupMember;
import org.eclipse.daanse.olap.cellformatter.FormatStringCellFormatter;
import org.eclipse.daanse.rolap.aggregator.DistinctCountAggregator;
import org.eclipse.daanse.rolap.common.agg.AggregationManager;
import org.eclipse.daanse.rolap.common.evaluator.RolapEvaluator;
import org.eclipse.daanse.rolap.common.evaluator.RolapEvaluatorRoot;

/**
 * The relational result: {@link ResultImpl} with the answers only the
 * relational provider can give. Cells are read through a
 * {@link BatchingCellReader} that collects cell requests and loads them from
 * the aggregation manager between passes; rollup policies and compound
 * slicers are carried by ROLAP members; the cell is a {@link RolapCell}.
 */
public class RolapResult extends ResultImpl {

    private BatchingCellReader batchingReader;

    public RolapResult( final Execution execution, boolean execute ) {
        super( execution, execute );
    }

    private OlapAggregationManager aggregationManager() {
        AbstractBasicContext abc = (AbstractBasicContext) execution.getDaanseStatement().getDaanseConnection().getContext();
        return abc.getAggregationManager();
    }

    /**
     * The evaluator of this art; whether dependencies are checked is decided above, for every catalog
     * alike.
     */
    @Override
    protected EvaluatorImpl plainEvaluator() {
        return new RolapEvaluator( new RolapResultEvaluatorRoot( this ) );
    }

    @Override
    protected CellReader createCellReader( Cube cube ) {
        batchingReader = new BatchingCellReader( execution, cube, aggregationManager() );
        return batchingReader;
    }

    @Override
    protected CellReader createAggregatingCellReader() {
        return ( (AggregationManager) aggregationManager() ).getCacheCellReader();
    }

    @Override
    protected Cell createCell( int[] pos, CellInfo ci ) {
        return new RolapCell( this, pos, ci );
    }

    @Override
    protected boolean loadPending() {
        return batchingReader.loadAggregations();
    }

    @Override
    protected void markDirty() {
        batchingReader.setDirty( true );
    }

    @Override
    protected void tracePhase() {
        execution.tracePhase( batchingReader.getHitCount(), batchingReader.getMissCount(),
                batchingReader.getPendingCount() );
    }

    @Override
    protected void publishCounters() {
        execution.setCellCacheHitCount( batchingReader.getHitCount() );
        execution.setCellCacheMissCount( batchingReader.getMissCount() );
        execution.setCellCachePendingCount( batchingReader.getPendingCount() );
    }

    @Override
    protected void beforeExecute( Cube cube ) {
        // only has an effect if caching has been disabled
        Star.of( cube ).clearCachedAggregations();
        // a formatter class a calculated measure of the query names fails the query before any cell
        makeQueryMeasureFormatters();
        // and one a calculated measure of the cube names: ROLAP fails when it makes the member
        // (RolapCalculatedMeasure.setProperty); the bound tree makes it here, for the cube asked
        for ( Member measure : cube.getMeasures() ) {
            if ( measure.isCalculated() ) {
                formatterFor( measure );
            }
        }
    }

    /** The formatters the placeholders of the bound tree's compound slicers carry (the shared placeholder has none). */
    // made on first use and declared without an initializer: the constructor of ResultImpl runs the query before
    // the fields of this class are initialized
    private Map<Member, FormatStringCellFormatter> placeholderFormatters;

    private synchronized Map<Member, FormatStringCellFormatter> placeholderFormatters() {
        if ( placeholderFormatters == null ) {
            placeholderFormatters = Collections.synchronizedMap( new IdentityHashMap<>() );
        }
        return placeholderFormatters;
    }

    @Override
    protected FormatStringCellFormatter formatterFor( Member measure ) {
        // a measure of the bound tree carries its own, and so does the placeholder of a slicer over it
        if ( measure instanceof RuntimeMeasure providerMeasure
            && providerMeasure.formatter() != null ) {
            return providerMeasure.formatter();
        }
        FormatStringCellFormatter placeholder = measure == null ? null : placeholderFormatters().get( measure );
        if ( placeholder != null ) {
            return placeholder;
        }
        // a calculated measure of the bound tree naming a formatter class (CELL_FORMATTER), as the provider's
        // result reads it
        return calculatedMeasureFormatter( measure );
    }

    @Override
    protected FormatStringCellFormatter cellFormatterNamed( Member measure, String className ) {
        CellFormatter made = FormatterFactory
            .instance().createCellFormatter( new FormatterCreateContext.Builder(
                measure.getUniqueName() ).formatterAttr( className ).build() );
        return made == null ? null : new UserDefinedCellFormatter( made );
    }

    @Override
    protected boolean needsDistinctRewrite( Member measure ) {
        return Star.isBaseMeasure( measure )
                && Star.of( measure ).aggregator() == DistinctCountAggregator.INSTANCE;
    }

    // the hooks below build ROLAP elements (rollup member, compound slicer placeholder) or narrow the result to ROLAP
    // types for callers

    @Override
    protected Member limitedRollupMember( Member source, Expression exp, HierarchyAccess access ) {
        // the runtime's rollup member over the subselect's members, as the provider makes it
        return source instanceof RuntimeMember member
            && !( source instanceof RuntimeLimitedMember )
                ? new RuntimeSubcubeRollupMember( member, exp, access ) : source;
    }

    @Override
    protected Member compoundSlicerPlaceholder( Member member, Calc calc, FormatStringCellFormatter formatter, TupleList tuples,
            int solveOrder ) {
        // the shared placeholder, with the formatter of the measure it stands for
        Member placeholder = super.compoundSlicerPlaceholder( member, calc, formatter, tuples, solveOrder );
        if ( formatter != null ) {
            placeholderFormatters().put( placeholder, formatter );
        }
        return placeholder;
    }

    // getCellMembers answers the api members of whichever tree runs (ResultImpl): a copy into RolapMember[] failed
    // every cell of the bound tree (ArrayStoreException)

    /**
     * The result root with the relational answer: the member of the connection's writeback scenario.
     */
    public static class RolapResultEvaluatorRoot extends ResultEvaluatorRoot {

        public RolapResultEvaluatorRoot( RolapResult result ) {
            super( result );
        }

        @Override
        protected CalculableMember scenarioMemberFor( Hierarchy hierarchy ) {
            return RolapEvaluatorRoot.scenarioMember( connection, hierarchy );
        }
    }
}
