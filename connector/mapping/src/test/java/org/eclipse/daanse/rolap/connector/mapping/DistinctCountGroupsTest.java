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

import org.eclipse.daanse.cwm.model.cwm.resource.relational.Column;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.RelationalFactory;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Schema;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.Table;
import org.eclipse.daanse.cwm.model.cwm.resource.relational.util.SQLSimpleTypes;
import org.eclipse.daanse.olap.metadata.model.CatalogDef;
import org.eclipse.daanse.olap.metadata.model.MeasureDef;
import org.eclipse.daanse.olap.metadata.model.MeasureGroupDef;
import org.eclipse.daanse.olap.metadata.model.PhysicalCubeDef;
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.BaseMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.CountMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.junit.jupiter.api.Test;

/**
 * A mapping group may count distinct values more than once (ROLAP and Mondrian read each with its own SQL); the
 * description follows SSAS, one distinct count per measure group. The connector goes through a mapping group in
 * order and opens a new group over the same facts at each further distinct count, named after it, so the measures
 * keep their mapping order.
 */
class DistinctCountGroupsTest {

    @Test
    void aSecondDistinctCountOpensAGroupOfItsOwnAndTheOrderStays() {
        CatalogDef described = MappingConnector.describe(catalog());

        PhysicalCubeDef cube = (PhysicalCubeDef) described.cubes().get(0);
        assertEquals(List.of("Sales", "Customers2"), cube.measureGroups().stream().map(MeasureGroupDef::name).toList());
        assertEquals(List.of("Amount", "Customers", "Units"), names(cube.measureGroups().get(0)).subList(0, 3));
        assertEquals(List.of("Customers2", "After"), names(cube.measureGroups().get(1)));
        // the group of its own reads the cube's facts and varies by every dimension, as one group does
        assertEquals(false, cube.measureGroups().get(1).hasFactsOfItsOwn());
        assertEquals(List.of(), cube.measureGroups().get(1).dimensions());
    }

    private static List<String> names(MeasureGroupDef group) {
        return group.measures().stream().map(MeasureDef::name).toList();
    }

    /** A cube over one fact table with five measures, two of them distinct counts. */
    private static Catalog catalog() {
        Column customer = column("CUSTOMER_ID");
        Column value = column("VALUE");
        Table fact = RelationalFactory.eINSTANCE.createTable();
        fact.setName("Fact");
        fact.getFeature().addAll(List.of(customer, value));
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(fact);
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(fact);

        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().addAll(List.of(sum("Amount", value), distinct("Customers", customer), sum("Units", value),
                distinct("Customers2", customer), sum("After", value)));

        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName("Sales");
        cube.setSource(source);
        cube.getMeasureGroups().add(group);

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().addAll(List.of(source, cube));
        return catalog;
    }

    private static BaseMeasure sum(String name, Column column) {
        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName(name);
        measure.setColumn(column);
        return measure;
    }

    private static BaseMeasure distinct(String name, Column column) {
        CountMeasure measure = MeasureFactory.eINSTANCE.createCountMeasure();
        measure.setName(name);
        measure.setColumn(column);
        measure.setDistinct(true);
        return measure;
    }

    private static Column column(String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.Sql99.integerType());
        return column;
    }
}
