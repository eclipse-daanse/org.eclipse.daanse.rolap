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
 *   Stefan Bischof (bipolis.org) - initial
 */
package org.eclipse.daanse.rolap.connector.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.metadata.model.CalculatedMemberDef;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.rolap.mapping.model.MdxExpression;
import org.eclipse.daanse.rolap.mapping.model.RolapMappingFactory;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMember;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.CalculatedMemberProperty;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;
import org.junit.jupiter.api.Test;

/**
 * The properties of a calculated member of the mapping reach the description as MDX: a text value quoted, a
 * numeric standard property (SOLVE_ORDER, MEMBER_ORDINAL) as the number it is -- as {@code RolapCube} reads the
 * mapping ({@code removeSurroundingQuotesIfNumericProperty}). Quoted, the runtime read no solve order at all
 * (a string literal is no numeric expression, {@code FormulaImpl.getSolveOrder}), and a catalog member with
 * SOLVE_ORDER 3000 lost against a query member with 10 (SolveOrderScopeIsolationTest under the bound tree).
 */
class CalculatedMemberPropertiesTest {

    @Test
    void aNumericStandardPropertyIsTheNumberATextPropertyAQuotedString() {
        CatalogDef described = MappingConnector.describe(catalogWithRatio());

        CalculatedMemberDef ratio = described.cubes().get(0).calculatedMembers().get(0);
        Map<String, String> properties = ratio.properties();
        assertEquals("3000", properties.get("SOLVE_ORDER"));
        assertEquals("\"0.0#\"", properties.get("FORMAT_STRING"));
    }

    /** A cube over one fact table with a sum and one calculated measure that names two properties. */
    private static Catalog catalogWithRatio() {
        Column value = RelationalFactory.eINSTANCE.createColumn();
        value.setName("VALUE");
        value.setType(SQLSimpleTypes.Sql99.integerType());
        Table table = RelationalFactory.eINSTANCE.createTable();
        table.setName("Fact");
        table.getFeature().add(value);
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(table);

        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(table);

        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName("Amount");
        measure.setColumn(value);
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);

        CalculatedMember ratio = LevelFactory.eINSTANCE.createCalculatedMember();
        ratio.setName("ratio");
        ratio.setFormula(mdx("[Measures].[Amount] / 2"));
        ratio.getCalculatedMemberProperties().add(property("SOLVE_ORDER", "3000"));
        ratio.getCalculatedMemberProperties().add(property("FORMAT_STRING", "0.0#"));

        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName("Sales");
        cube.setSource(source);
        cube.getMeasureGroups().add(group);
        cube.getCalculatedMembers().add(ratio);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().addAll(List.of(source, cube));
        return catalog;
    }

    private static CalculatedMemberProperty property(String name, String value) {
        CalculatedMemberProperty property = LevelFactory.eINSTANCE.createCalculatedMemberProperty();
        property.setName(name);
        property.setValue(value);
        return property;
    }

    private static MdxExpression mdx(String body) {
        MdxExpression expression = RolapMappingFactory.eINSTANCE.createMdxExpression();
        expression.setBody(body);
        return expression;
    }
}
