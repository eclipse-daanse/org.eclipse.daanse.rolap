/*
 * This software is subject to the terms of the Eclipse Public License v1.0
 * Agreement, available at the following URL:
 * http://www.eclipse.org/legal/epl-v10.html.
 * You must accept the terms of that agreement to use this software.
 *
 * Copyright (C) 2001-2005 Julian Hyde
 * Copyright (C) 2005-2017 Hitachi Vantara and others
 * All Rights Reserved.
 *
 * jhyde, 30 August, 2001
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

package org.eclipse.daanse.rolap.common;

import org.eclipse.daanse.olap.api.element.StoredMeasure;
import org.eclipse.daanse.olap.api.element.Dimension;
import org.eclipse.daanse.olap.api.element.Level;
import org.eclipse.daanse.olap.api.element.Hierarchy;
import org.eclipse.daanse.rolap.common.binding.Star;
import org.eclipse.daanse.olap.api.element.Cube;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.daanse.olap.api.element.Member;
import org.eclipse.daanse.olap.api.element.OlapElement;
import org.eclipse.daanse.olap.api.evaluator.Evaluator;
import org.eclipse.daanse.olap.api.exception.OlapRuntimeException;
import org.eclipse.daanse.olap.api.result.CellValue;
import org.eclipse.daanse.olap.api.result.NullValue;
import org.eclipse.daanse.olap.common.Util;
import org.eclipse.daanse.rolap.api.element.RolapMember;
import org.eclipse.daanse.rolap.common.agg.CellRequest;
import org.eclipse.daanse.rolap.common.agg.DrillThroughCellRequest;
import org.eclipse.daanse.rolap.common.agg.CompoundPredicateInfo;
import org.eclipse.daanse.rolap.common.evaluator.RolapEvaluator;
import org.eclipse.daanse.olap.api.result.CellReader;
import org.eclipse.daanse.rolap.common.result.RolapCell;
import org.eclipse.daanse.rolap.common.star.RolapStar;
import org.eclipse.daanse.rolap.common.star.StarPredicate;
import org.eclipse.daanse.rolap.element.RolapProperty;


/**
 * RolapAggregationManager manages all
 * {@link org.eclipse.daanse.rolap.common.agg.Segment}s in the system.
 *
 *  The bits of the implementation which depend upon dimensional concepts
 * RolapMember, etc.) live in this class, and the other bits live
 * in the derived class, {@link org.eclipse.daanse.rolap.common.agg.AggregationManager}.
 *
 * @author jhyde
 * @since 30 August, 2001
 */
public abstract class RolapAggregationManager {

    private final static String drillthroughCalculatedMember =
        "Can''t perform drillthrough operations because ''{0}'' is a calculated member.";

    /**
     * Creates the RolapAggregationManager.
 */
    protected RolapAggregationManager() {
    }

    /**
     * Creates a request to evaluate the cell identified by
     * members.
     *
     * If any of the members is the null member, returns
     * null, since there is no cell. If the measure is calculated, returns
     * null.
     *
     * @param members Set of members which constrain the cell
     * @return Cell request, or null if the requst is unsatisfiable
 */
    public static CellRequest makeRequest(final Member[] members) {
        return makeCellRequest(
            members, false, false, null, null, null,
            Collections.<OlapElement>emptyList());
    }

    /**
     * Creates a request for the fact-table rows underlying the cell identified
     * by members.
     *
     * If any of the members is the null member, returns null, since there
     * is no cell. If the measure is calculated, returns null.
     *
     * @param members           Set of members which constrain the cell
     *
     * @param extendedContext   If true, add non-constraining columns to the
     *                          query for levels below each current member.
     *                          This additional context makes the drill-through
     *                          queries easier for humans to understand.
     *
     * @param cube              Cube
     * @return Cell request, or null if the requst is unsatisfiable
 */
    public static DrillThroughCellRequest makeDrillThroughRequest(
        final Member[] members,
        final boolean extendedContext,
        Cube cube,
        List<OlapElement> returnClauseMembers)
    {
        assert cube != null;

        List<OlapElement> applicableMembers = getApplicableReturnClauseMembers(
            cube, members, returnClauseMembers, extendedContext);

        List<OlapElement> nonApplicableMembers =new ArrayList<OlapElement>();
        nonApplicableMembers.addAll(returnClauseMembers);
        nonApplicableMembers.removeAll(applicableMembers);

        return (DrillThroughCellRequest) makeCellRequest(
            members, true, extendedContext, cube, null, applicableMembers,
            nonApplicableMembers);
    }

    /**
     * Returns a List of OlapElement consisting of elements present on
     * the base cube in context.  If drillthrough is happening on a virtual
     * cube this may exclude non-conforming dimensions, for example.
 */
    private static List<OlapElement> getApplicableReturnClauseMembers(
        Cube cube, Member[] members,
        List<OlapElement> returnClauseMembers, boolean extendedContext)
    {
        if (!extendedContext || returnClauseMembers == null) {
            return Collections.emptyList();
        }
        List<OlapElement> applicableReturnClauseMembers =
            new ArrayList<>();
        final Cube drillthroughCube = getDrillthroughCube(cube, members);
        final Map<String, OlapElement> measureUniqueNameMap =
            getMeasureUniqueNameMap(drillthroughCube);

        for (OlapElement olapElement : returnClauseMembers) {
            if (isClosureFor(olapElement)) {
                continue;
            }
            if (olapElement instanceof RolapProperty) {
            	applicableReturnClauseMembers.add(olapElement);
            }
            if (hierarchyPresentOnCube(drillthroughCube, olapElement)) {
                applicableReturnClauseMembers.add(olapElement);
            } else if (measureUniqueNameMap
                .containsKey(olapElement.getUniqueName()))
            {
                // add the drillthrough cubes measure, not the one
                // potentially from a virtual cube
                applicableReturnClauseMembers.add(
                    measureUniqueNameMap.get(olapElement.getUniqueName()));
            }
        }
        return applicableReturnClauseMembers;
    }

    private static Map<String, OlapElement> getMeasureUniqueNameMap(
        Cube drillthroughCube)
    {
        final Map<String, OlapElement> measureUniqueNameMap =
            new HashMap<>();
        for (Member measureMember : drillthroughCube.getMeasures())  {
            measureUniqueNameMap
                .put(measureMember.getUniqueName(), measureMember);
        }
        return measureUniqueNameMap;
    }

    private static boolean hierarchyPresentOnCube(
        Cube cube, OlapElement olapElement)
    {
        return cube.getHierarchies().contains(olapElement.getHierarchy());
    }

    private static Cube getDrillthroughCube(
        Cube cube, Member[] members)
    {
        Cube drillthroughCube =
            RolapCell.chooseDrillThroughCube(members, cube);
        if (drillthroughCube == null) {
            drillthroughCube = cube;
        }
        return drillthroughCube;
    }

    private static boolean isClosureFor(OlapElement olapElement) {
        Hierarchy hierarchy = olapElement.getHierarchy();
        return Star.isCubeHierarchy(hierarchy) && Star.of(hierarchy).isClosure();
    }

    /**
     * Creates a request to evaluate the cell identified by the context
     * specified in evaluator.
     *
     * If any of the members from the context is the null member, returns
     * null, since there is no cell. If the measure is calculated, returns
     * null.
     *
     * @param evaluator the cell specified by the evaluator context
     * @return Cell request, or null if the requst is unsatisfiable
 */
    public static CellRequest makeRequest(
        RolapEvaluator evaluator)
    {
        final CellRequest request =
            makeCellRequest(
                evaluator.getNonAllMembers(),
                false,
                false,
                null,
                evaluator, null,
                Collections.<OlapElement>emptyList());
        if (request == null) {
            // Current request cannot be processed. Per API, return null.
            return null;
        }
		List<?> aggList = evaluator.getAggregationLists();
		if (aggList == null || aggList.isEmpty()) {
            return request;
        }
        // convert aggregation lists to compound predicates
        if (!applyCompoundPredicates(evaluator, request)) {
            // unsatisfiable
            return null;
        }
        return request;
    }

    /**
     * Retrieves CompoundPredicateInfo for each tuple in the evaluator's
     * aggregationLists.  Uses this to add the predicate (and its string
     * representation) to the cell request.
     * Returns false if any predicate results in an unsatisfiable request.
 */
    private static boolean applyCompoundPredicates(
        RolapEvaluator evaluator, CellRequest request)
    {
        final Member[] currentMembers = evaluator.getNonAllMembers();
        final Member measure = currentMembers[0];
        for (List<List<Member>> aggregationList
            : evaluator.getAggregationLists())
        {
            CompoundPredicateInfo predicateInfo =
                    getCompoundPredicateInfo(
                        evaluator, measure, aggregationList);
            if (!predicateInfo.isSatisfiable()) {
                return false;
            }
            if (predicateInfo.getPredicate() != null) {
                request.addAggregateList(
                    predicateInfo.getBitKey(),
                    predicateInfo.getPredicate(),
                    predicateInfo.getWirePredicate());
            }
        }
        return true;
    }

    /**
     * Retrieves CompoundPredicateInfo for the aggregationList.
     * If the aggregationList is the slicer, will attempt to retrieve the
     * pre-built slicer predicate info from the evaluator.  This avoids the
     * overhead of building the slicer predicates for every cell request.
 */
    private static CompoundPredicateInfo getCompoundPredicateInfo(
        RolapEvaluator evaluator,
        Member measure,
        List<List<Member>> aggregationList)
    {
        CompoundPredicateInfo predicateInfo;
        if (aggregationList.equals(evaluator.getSlicerTuples())) {
            // slicer predicate is built once in the evaluator to
            // avoid unnecessary duplicate effort
            predicateInfo = evaluator.getSlicerPredicateInfo();
            // OlapElementBase.equals is equalsOlapElement (same class, same unique name)
            if (!((StoredMeasure) measure).getCube().equals(predicateInfo.getCube())) {
                predicateInfo = new CompoundPredicateInfo(
                    aggregationList, measure, evaluator);
                evaluator.setSlicerPredicateInfo(predicateInfo);
            }
        } else {
            predicateInfo =  new CompoundPredicateInfo(
                aggregationList, measure, evaluator);
        }
        return predicateInfo;
    }

    private static CellRequest makeCellRequest(
        final Member[] members,
        boolean drillThrough,
        final boolean extendedContext,
        Cube cube,
        Evaluator evaluator, List<OlapElement> fieldsList,
        List<OlapElement> nonApplicableFields)
    {
        // Need cube for drill-through requests
        assert drillThrough == (cube != null);

        if (extendedContext) {
            assert (drillThrough);
        }

        final Member measure;
        if (drillThrough) {
            cube = RolapCell.chooseDrillThroughCube(members, cube);
            if (cube == null) {
                return null;
            }
            if (members.length > 0
                && Star.isStored(members[0]))
            {
                measure = members[0];
            } else {
                measure = cube.getMeasures().getFirst();
            }
        } else {
            if (members.length > 0
                && Star.isStored(members[0]))
            {
                measure = members[0];
            } else {
                return null;
            }
        }

        final RolapStar.Measure starMeasure =
            Star.of(measure).starMeasure();
        final Cube measureCube = ((StoredMeasure) measure).getCube();
        assert starMeasure != null;
        final CellRequest request;
        if (drillThrough) {
            request =
                new DrillThroughCellRequest(
                    starMeasure, extendedContext, nonApplicableFields);
        } else {
            request =
                new CellRequest(starMeasure, extendedContext, drillThrough);
        }

        // Since 'request.extendedContext == false' is a well-worn code path,
        // we have moved the test outside the loop.
        if (extendedContext) {
            boolean isAllowDefaultMembers = true;
            if (fieldsList != null && !fieldsList.isEmpty()) {
                // If a field list was specified, there will be some columns
                // to include in the result set, other that we don't. This
                // happens when the MDX is a DRILLTHROUGH operation and
                // includes a RETURN clause.
                for (OlapElement member : fieldsList) {
                    addNonConstrainingColumns(member, cube, request);
                }
                isAllowDefaultMembers = false;
            }
            for (int i = 1; i < members.length; i++) {
                final Member member = members[i];
                if (Star.of(member.getHierarchy()).isClosure()) {
                    continue;
                }

                // the all member of a hierarchy with one (RolapMember.isAllMember), not the member's own flag
                if (!isAllowDefaultMembers && member.getLevel().getHierarchy().hasAll()
                    && member.getLevel().getDepth() == 0) {
                    continue;
                }

                addNonConstrainingColumns(member, cube, request);

                final boolean needToReturnNull =
                    Star.of(member.getLevel()).constrainRequest(
                        member, measureCube, request);
                if (needToReturnNull) {
                    return null;
                }
            }

        } else {
            for (int i = 1; i < members.length; i++) {
                final Member member = members[i];
                if (!Star.isCubeMember(member)) {
                    continue;
                }
                final boolean needToReturnNull =
                    Star.of(member.getLevel()).constrainRequest(
                        member, measureCube, request);
                if (needToReturnNull) {
                    // check to see if the current member is part of an ignored
                    // unrelated dimension
                    if (evaluator == null
                        || !evaluator.mightReturnNullForUnrelatedDimension()
                        || evaluator.needToReturnNullForUnrelatedDimension(
                            new Member[] {member})) {
                        return null;
                    }
                }
            }
        }
        return request;
    }

    /**
     * Adds the key columns as non-constraining columns. For
     * example, if they asked for [Gender].[M], [Store].[USA].[CA]
     * then the following levels are in play:
     *   Gender = 'M'
     *   Marital Status not constraining
     *   Nation = 'USA'
     *   State = 'CA'
     *   City not constraining
     *
     *
     * Note that [Marital Status] column is present by virtue of
     * the implicit [Marital Status].[All] member. Hence the SQL
     *
     *
     *   select [Marital Status], [City]
     *   from [Star]
     *   where [Gender] = 'M'
     *   and [Nation] = 'USA'
     *   and [State] = 'CA'
     *
     *
     * @param member Member to constraint
     * @param baseCube base cube if virtual
     * @param request Cell request
 */
    private static void addNonConstrainingColumns(
        final Member member,
        final Cube baseCube,
        final CellRequest request)
    {
        final List<? extends Level> levels = member.getHierarchy().getLevels();
        for (int j = levels.size() - 1, depth = member.getLevel().getDepth();
             j > depth; j--)
        {
            final Level level = levels.get(j);
            RolapStar.Column column = Star.of(level).starKeyColumn(baseCube);
            if (column != null) {
                request.addConstrainedColumn(column, null);
                if (request.extendedContext
                    && Star.of(level).nameExp().isPresent())
                {
                    final RolapStar.Column nameColumn = column.getNameColumn();
                    Util.assertTrue(nameColumn != null);
                    request.addConstrainedColumn(nameColumn, null);
                }
            }
        }
    }

    private static void addNonConstrainingColumns(
        final OlapElement member,
        final Cube baseCube,
        final CellRequest request)
    {
        // a RETURN clause names elements of the cube: its levels, hierarchies and dimensions are the cube's uses
        Level level = switch (member) {
            case Level cubeLevel -> cubeLevel;
            case Hierarchy ignored -> {
                Level lvl = member.getHierarchy().getLevels().getFirst();
                yield lvl.isAll() ? lvl.getChildLevel() : lvl;
            }
            case Dimension ignored -> {
                Level lvl = member.getHierarchy().getLevels().getFirst();
                yield lvl.isAll() ? lvl.getChildLevel() : lvl;
            }
            case RolapProperty property -> {
                RolapStar.Column propertyColumn = property.getColumn();
                if (propertyColumn != null) {
                    request.addConstrainedColumn(propertyColumn, null);
                    ((DrillThroughCellRequest) request).addDrillThroughColumn(propertyColumn);
                }
                yield null;
            }
            case RolapStar.Measure measure -> {
                ((DrillThroughCellRequest) request).addDrillThroughMeasure(measure);
                yield null;
            }
            case Member baseCubeMeasure when Star.isBaseMeasure(baseCubeMeasure) -> {
                ((DrillThroughCellRequest) request)
                    .addDrillThroughMeasure(Star.of(baseCubeMeasure).starMeasure());
                yield null;
            }
            case Member calculated when calculated.isMeasure() && calculated.isCalculated() ->
                throw new OlapRuntimeException(MessageFormat.format(drillthroughCalculatedMember,
                    member.getUniqueName()));
            default ->
                throw new OlapRuntimeException("Unknown member type in DRILLTHROUGH operation.");
        };
        if (level == null) {
            return;
        }
        RolapStar.Column column = Star.of(level).starKeyColumn(baseCube);
        if (column != null) {
            request.addConstrainedColumn(column, null);
            ((DrillThroughCellRequest)request).addDrillThroughColumn(column);
            if (request.extendedContext
                && Star.of(level).nameExp().isPresent())
            {
                final RolapStar.Column nameColumn = column.getNameColumn();
                Util.assertTrue(nameColumn != null);
                request.addConstrainedColumn(nameColumn, null);
                ((DrillThroughCellRequest)request).addDrillThroughColumn(nameColumn);
            }

        }
    }


    /**
     * Retrieves the value of a cell from the cache.
     *
     * @param request Cell request
     *  request != null and !request.isUnsatisfiable()
     * @return Cell value, or null if cell is not in any aggregation in cache,
     *   or {@link org.eclipse.daanse.olap.api.result.NullValue#INSTANCE} if
     *   cell's value is null
 */
    public abstract Object getCellFromCache(CellRequest request);

    /**
     * Generates a SQL statement which will return the rows which contribute to
     * this request.
     *
     * @param request Cell request
     * @param countOnly If true, return a statment which returns only the count
     * @param starPredicateSlicer A StarPredicate representing slicer positions
     * that could not be represented by the CellRequest, or
     * null if no additional predicate is necessary.
     * @return SQL statement
 */
    public abstract String getDrillThroughSql(
        DrillThroughCellRequest request,
        StarPredicate starPredicateSlicer,
        List<OlapElement> fields,
        boolean countOnly);

    /**
     * Returns a {@link org.eclipse.daanse.olap.api.result.CellReader} which reads cells from cache.
 */
    public CellReader getCacheCellReader() {
        return new CellReader() {
            // implement CellReader
            @Override
			public CellValue get(Evaluator evaluator) {
                CellRequest request = makeRequest((RolapEvaluator) evaluator);
                if (request == null || request.isUnsatisfiable()) {
                    // request out of bounds
                    return NullValue.INSTANCE;
                }
                final Object o = getCellFromCache(request);
                // This reader never lies: a cell that is in no aggregation
                // is treated as an evaluated NULL. The probe API keeps the
                // object convention (raw value / NullValue.INSTANCE / null);
                // the CellValue boundary starts at this reader.
                return toCellValue(o, NullValue.INSTANCE);
            }

            @Override
			public int getMissCount() {
                return 0; // RolapAggregationManager never lies
            }

            @Override
			public boolean isDirty() {
                return false;
            }
        };
    }

    /**
     * Bridges the object convention of the cache probe API (raw value,
     * {@link NullValue#INSTANCE} for a stored NULL, Java {@code null} for
     * "not in cache") into the sealed {@link CellValue} protocol of the
     * {@link org.eclipse.daanse.olap.api.result.CellReader} chain.
     *
     * @param o          cell value from the probe API
     * @param whenAbsent state to report when the cache has no answer
 */
    public static CellValue toCellValue(Object o, CellValue whenAbsent) {
        if (o == null) {
            return whenAbsent;
        }
        if (o instanceof CellValue cv) {
            return cv;
        }
        return CellValue.fromLegacyValue(o);
    }

}
