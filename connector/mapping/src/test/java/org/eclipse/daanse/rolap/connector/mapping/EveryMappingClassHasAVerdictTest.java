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
 */
package org.eclipse.daanse.rolap.connector.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.eclipse.daanse.rolap.mapping.model.RolapMappingPackage;
import org.eclipse.daanse.rolap.mapping.model.access.common.CommonPackage;
import org.eclipse.daanse.rolap.mapping.model.access.database.DatabasePackage;
import org.eclipse.daanse.rolap.mapping.model.access.olap.OlapPackage;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogPackage;
import org.eclipse.daanse.rolap.mapping.model.database.aggregation.AggregationPackage;
import org.eclipse.daanse.rolap.mapping.model.database.relational.RelationalPackage;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourcePackage;
import org.eclipse.daanse.rolap.mapping.model.database.writeback.WritebackPackage;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubePackage;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.action.ActionPackage;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasurePackage;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionPackage;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyPackage;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelPackage;
import org.eclipse.daanse.rolap.mapping.model.olap.format.FormatPackage;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EPackage;
import org.junit.jupiter.api.Test;

/**
 * The conformance matrix of the connector: every class of the rolap mapping model has a verdict -- what the
 * description makes of it, or why the connector refuses it. A class the mapping gains fails this test until it has
 * one, so the connector cannot silently drop a part of a catalog.
 */
class EveryMappingClassHasAVerdictTest {

    private static final List<EPackage> PACKAGES = List.of(
            RolapMappingPackage.eINSTANCE,
            CatalogPackage.eINSTANCE,
            CommonPackage.eINSTANCE,
            DatabasePackage.eINSTANCE,
            OlapPackage.eINSTANCE,
            AggregationPackage.eINSTANCE,
            RelationalPackage.eINSTANCE,
            SourcePackage.eINSTANCE,
            WritebackPackage.eINSTANCE,
            ActionPackage.eINSTANCE,
            CubePackage.eINSTANCE,
            MeasurePackage.eINSTANCE,
            DimensionPackage.eINSTANCE,
            HierarchyPackage.eINSTANCE,
            LevelPackage.eINSTANCE,
            FormatPackage.eINSTANCE);

    /** The verdict per class, by the class's package and name. */
    private static final Map<String, String> VERDICTS = new TreeMap<>();

    static {
        VERDICTS.put("model.AbstractElement", "name, description: the name of every element; descriptions are not carried yet");
        VERDICTS.put("model.MdxExpression", "the body as MDX text of a formula, a named set, a KPI part");
        VERDICTS.put("model.Parameter", "CatalogBuilder.parameter (name, kind, default, modifiable)");
        VERDICTS.put("catalog.Catalog", "CatalogDef; dimensions shared by identity, cubes, roles, default role, parameters, schemas met");
        VERDICTS.put("common.AccessRole", "RoleBuilder; a role that references others is a union role");
        VERDICTS.put("common.AccessCatalogGrant", "RoleBuilder.catalog, its cube and database schema grants");
        VERDICTS.put("database.AccessDatabaseSchemaGrant", "Grants.DatabaseSchemaGrant over the schema identity");
        VERDICTS.put("database.AccessTableGrant", "Grants.TableGrant over the table identity");
        VERDICTS.put("database.AccessColumnGrant", "Grants.ColumnGrant over the column identity");
        VERDICTS.put("olap.AccessCubeGrant", "RoleBuilder.cube with its dimension and hierarchy grants");
        VERDICTS.put("olap.AccessDimensionGrant", "CubeGrantBuilder.dimension per usage of the dimension");
        VERDICTS.put("olap.AccessHierarchyGrant", "CubeGrantBuilder.hierarchy with top/bottom level and rollup");
        VERDICTS.put("olap.AccessMemberGrant", "HierarchyGrantBuilder.member");
        VERDICTS.put("aggregation.AggregationExclude", "AggregationExcludeDef on CubeFacts or on a pattern table");
        VERDICTS.put("aggregation.AggregationForeignKey", "AggregationTableDef.ForeignKey");
        VERDICTS.put("aggregation.AggregationLevel", "AggregationTableDef.Level with its columns and collapsed flag");
        VERDICTS.put("aggregation.AggregationLevelProperty", "AggregationTableDef.LevelProperty");
        VERDICTS.put("aggregation.AggregationMeasure", "AggregationTableDef.Measure with its rollup type");
        VERDICTS.put("aggregation.AggregationMeasureFactCount", "AggregationTableDef.MeasureFactCount");
        VERDICTS.put("aggregation.AggregationTable", "AggregationTableDef.Columns of either kind");
        VERDICTS.put("aggregation.ExplicitAggregationTable", "AggregationTableDef.ByName over the table identity");
        VERDICTS.put("aggregation.PatternAggregationTable", "AggregationTableDef.ByPattern");
        VERDICTS.put("aggregation.AggregationColumnName", "a column of AggregationTableDef.Columns (fact count, ignored)");
        VERDICTS.put("relational.ExpressionColumn", "SqlExpressionColumnDef with its dialect statements; a measure over one is refused");
        VERDICTS.put("relational.DialectSqlView", "the statements of RelationalSource.SqlSelect");
        VERDICTS.put("relational.InlineTable", "a TableDef with its columns and InlineTableDef rows");
        VERDICTS.put("relational.OrderedColumn", "OrderedColumnDef");
        VERDICTS.put("source.JoinedQueryElement", "RelationalSource.Element (alias, key, source)");
        VERDICTS.put("source.RelationalSource", "RelationalSource of one of its kinds; another kind is refused");
        VERDICTS.put("source.TableSource", "RelationalSource.Table (alias, table identity, where, hints); its aggregation tables go to CubeFacts");
        VERDICTS.put("source.SqlSelectSource", "RelationalSource.SqlSelect");
        VERDICTS.put("source.JoinSource", "RelationalSource.Join");
        VERDICTS.put("source.InlineTableSource", "RelationalSource.Inline");
        VERDICTS.put("source.SqlStatement", "SqlStatement (dialects, text)");
        VERDICTS.put("source.TableQueryOptimizationHint", "RelationalSource.OptimizationHint");
        VERDICTS.put("writeback.WritebackAttribute", "WritebackTableDef.Attribute by usage name");
        VERDICTS.put("writeback.WritebackTable", "WritebackTableDef on CubeFacts");
        VERDICTS.put("action.Action", "a drill-through action is carried; any other kind is refused");
        VERDICTS.put("action.DrillThroughAction", "CubeBuilder.drillThrough with its returns as MDX");
        VERDICTS.put("action.DrillThroughAttribute", "a return [usage].[hierarchy].[level](.[property]); without level refused");
        VERDICTS.put("cube.Cube", "a physical or virtual cube; another kind is refused");
        VERDICTS.put("cube.PhysicalCube", "CubeBuilder with facts, joins, measures, actions, writeback");
        VERDICTS.put("cube.VirtualCube", "VirtualCubeBuilder");
        VERDICTS.put("cube.CubeConnector", "VirtualCubeBuilder.cube with ignoreUnrelatedDimensions");
        VERDICTS.put("cube.MeasureGroup", "the measures of the cube; a group of the mapping is an ordering container (A), not a fact set");
        VERDICTS.put("cube.Kpi", "KpiBuilder");
        VERDICTS.put("measure.MinMeasure", "AggregatorDef.Standard.MIN");
        VERDICTS.put("measure.MaxMeasure", "AggregatorDef.Standard.MAX");
        VERDICTS.put("measure.SumMeasure", "AggregatorDef.Standard.SUM");
        VERDICTS.put("measure.AvgMeasure", "AggregatorDef.Standard.AVG");
        VERDICTS.put("measure.NoneMeasure", "AggregatorDef.Standard.NONE");
        VERDICTS.put("measure.CountMeasure", "AggregatorDef.Standard.COUNT");
        VERDICTS.put("measure.TextAggMeasure", "AggregatorDef.TextAgg over the mapping order columns");
        VERDICTS.put("measure.BitAggMeasure", "AggregatorDef.BitAgg");
        VERDICTS.put("measure.PercentileMeasure", "AggregatorDef.Percentile over its column");
        VERDICTS.put("measure.NthAggMeasure", "AggregatorDef.NthValue over the mapping order columns");
        VERDICTS.put("measure.CustomMeasure", "refused by name: a SQL template the description has no form for");
        VERDICTS.put("measure.SQLExpressionBaseMeasure", "refused by name: a measure over a SQL expression");
        VERDICTS.put("measure.ColumnBaseMeasure", "MeasureBuilder.column");
        VERDICTS.put("measure.BaseMeasure", "MeasureBuilder: kind, format string, formatter by name, folder, visibility");
        VERDICTS.put("measure.WritebackMeasure", "WritebackTableDef.Measure");
        VERDICTS.put("dimension.Dimension", "a shared dimension of the description, one per mapping dimension");
        VERDICTS.put("dimension.DimensionConnector", "a usage of the cube, with its foreign key as UsageJoin (the fact column of that name)");
        VERDICTS.put("dimension.TimeDimension", "DimensionBuilder.time");
        VERDICTS.put("dimension.StandardDimension", "DimensionBuilder");
        VERDICTS.put("dimension.NamedSet", "AbstractCubeBuilder.namedSet; a catalog set is known to every cube");
        VERDICTS.put("hierarchy.Hierarchy", "HierarchyBuilder with rows; a member reader of its own is refused by name");
        VERDICTS.put("hierarchy.ExplicitHierarchy", "HierarchyBuilder with its levels");
        VERDICTS.put("hierarchy.ParentChildHierarchy", "HierarchyBuilder.parentChild with ParentChildColumns");
        VERDICTS.put("hierarchy.ParentChildLink", "ParentChildColumns.Closure");
        VERDICTS.put("level.MemberLike", "the name, caption and visibility of a member, a measure, a calculated member");
        VERDICTS.put("level.Member", "the abstract base of calculated members and measures");
        VERDICTS.put("level.Level", "LevelBuilder with kind, LevelColumns, ordinal, hide condition, formatter by name");
        VERDICTS.put("level.MemberProperty", "LevelBuilder.propertyFormattedBy with its column");
        VERDICTS.put("level.CalculatedMember", "AbstractCubeBuilder.calculatedMember");
        VERDICTS.put("level.CalculatedMemberProperty", "a property of a calculated member as MDX");
        VERDICTS.put("level.MemberReaderParameter", "refused with the hierarchy that names a member reader");
        VERDICTS.put("format.Formatter", "a formatter named by class (FormatterSpec.ByName)");
        VERDICTS.put("format.CellFormatter", "MeasureBuilder.formatterNamed");
        VERDICTS.put("format.MemberFormatter", "LevelBuilder.memberFormatterNamed");
        VERDICTS.put("format.MemberPropertyFormatter", "LevelBuilder.propertyFormattedBy");
    }

    @Test
    void everyClassOfTheMappingHasAVerdictAndEveryVerdictAClass() {
        List<String> classes = new ArrayList<>();
        for (EPackage ePackage : PACKAGES) {
            for (EClassifier classifier : ePackage.getEClassifiers()) {
                if (classifier instanceof EClass eClass) {
                    classes.add(ePackage.getName() + "." + eClass.getName() + (eClass.isAbstract() ? " (abstract)" : ""));
                }
            }
        }
        List<String> without = classes.stream().filter(c -> !VERDICTS.containsKey(c.replace(" (abstract)", "")))
                .toList();
        List<String> stale = VERDICTS.keySet().stream()
                .filter(v -> classes.stream().noneMatch(c -> c.replace(" (abstract)", "").equals(v))).toList();
        assertEquals(List.of(), without, "classes of the mapping without a verdict");
        assertEquals(List.of(), stale, "verdicts for classes the mapping no longer has");
    }
}
