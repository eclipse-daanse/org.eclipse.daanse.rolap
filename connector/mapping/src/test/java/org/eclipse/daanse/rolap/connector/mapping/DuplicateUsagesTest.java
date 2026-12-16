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
import org.eclipse.daanse.rolap.mapping.model.catalog.Catalog;
import org.eclipse.daanse.rolap.mapping.model.catalog.CatalogFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.SourceFactory;
import org.eclipse.daanse.rolap.mapping.model.database.source.TableSource;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.CubeFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.MeasureGroup;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.PhysicalCube;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.MeasureFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.cube.measure.SumMeasure;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.DimensionFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.HierarchyFactory;
import org.eclipse.daanse.rolap.mapping.model.olap.dimension.hierarchy.level.LevelFactory;

import org.junit.jupiter.api.Test;

/**
 * A cube of the mapping that uses a dimension twice under one name keeps the first usage, as Mondrian does
 * ({@code RolapCube.createUsage}: a duplicate is dropped with a warning) and the ROLAP port reads it (by name, the
 * first); the description itself stays strict -- one name, one usage, as SSAS has it.
 */
class DuplicateUsagesTest {

    @Test
    void aSecondUsageOfANameIsDroppedTheFirstStays() {
        CatalogDef described = MappingConnector.describe(catalogWithTwoUsagesOfOneName());

        var usages = described.cubes().get(0).dimensions();
        assertEquals(1, usages.stream().filter(u -> u.name().equals("Store Type")).count());
        assertEquals("FIRST_ID", usages.stream().filter(u -> u.name().equals("Store Type")).findFirst().orElseThrow()
                .join().foreignKey().name());
    }

    /** A cube over one fact table that uses one dimension twice under the name Store Type. */
    private static Catalog catalogWithTwoUsagesOfOneName() {
        Column first = column("FIRST_ID");
        Column second = column("SECOND_ID");
        Column value = column("VALUE");
        Column type = column("TYPE");
        Table fact = RelationalFactory.eINSTANCE.createTable();
        fact.setName("Fact");
        fact.getFeature().addAll(List.of(first, second, value, type));
        Schema schema = RelationalFactory.eINSTANCE.createSchema();
        schema.setName("S");
        schema.getOwnedElement().add(fact);
        TableSource source = SourceFactory.eINSTANCE.createTableSource();
        source.setTable(fact);

        var level = LevelFactory.eINSTANCE.createLevel();
        level.setName("Type");
        level.setColumn(type);
        var hierarchy = HierarchyFactory.eINSTANCE
                .createExplicitHierarchy();
        hierarchy.setHasAll(true);
        hierarchy.setSource(source);
        hierarchy.getLevels().add(level);
        var dimension = DimensionFactory.eINSTANCE
                .createStandardDimension();
        dimension.setName("Store Type");
        dimension.getHierarchies().add(hierarchy);

        SumMeasure measure = MeasureFactory.eINSTANCE.createSumMeasure();
        measure.setName("Amount");
        measure.setColumn(value);
        MeasureGroup group = CubeFactory.eINSTANCE.createMeasureGroup();
        group.getMeasures().add(measure);

        PhysicalCube cube = CubeFactory.eINSTANCE.createPhysicalCube();
        cube.setName("Alternate Sales");
        cube.setSource(source);
        cube.getMeasureGroups().add(group);
        for (Column foreignKey : List.of(first, second)) {
            var connector = DimensionFactory.eINSTANCE
                    .createDimensionConnector();
            connector.setOverrideDimensionName("Store Type");
            connector.setDimension(dimension);
            connector.setForeignKey(foreignKey);
            cube.getDimensionConnectors().add(connector);
        }

        Catalog catalog = CatalogFactory.eINSTANCE.createCatalog();
        catalog.setName("C");
        catalog.getImportedElement().add(schema);
        catalog.getOwnedElement().addAll(List.of(source, level, hierarchy, dimension, cube));
        return catalog;
    }

    private static Column column(String name) {
        Column column = RelationalFactory.eINSTANCE.createColumn();
        column.setName(name);
        column.setType(SQLSimpleTypes.Sql99.integerType());
        return column;
    }
}
